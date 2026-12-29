"""Проверка testflight.py без Apple: подставной App Store Connect в памяти. Запуск: python3 test_testflight.py.

Главное: внешнему тестировщику открывается ровно та сборка, что нужно; повторный запуск ничего не дублирует; в журнал не
попадают ни имена, ни почты, ни телефоны, ни ссылка.
"""
import base64
import json
import os
import re
import subprocess
import sys
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, padding, rsa

SCRIPT = Path(__file__).with_name("testflight.py")
VERSION = re.search(r"versionName=(\S+)", (SCRIPT.parents[2] / "version.properties").read_text()).group(1)
NOTES = SCRIPT.parents[2] / "release-notes" / f"v{VERSION}.md"
LINK = "https://testflight.example/join/SECRET"
PRIVATE = {"contactFirstName": "Имярек", "contactLastName": "Фамильев", "contactPhone": "+70000000000", "contactEmail": "mail@example.org"}
FEEDBACK = "feedback@example.org"


class Apple:
    """Состояние App Store Connect: приложения planovo и donor, одна сборка и внутренняя группа."""

    def __init__(self):
        self.groups = {"in": {"name": "Семья", "isInternalGroup": True}}
        self.in_groups = {"in": ["b1"]}
        self.state = "READY_FOR_BETA_SUBMISSION"
        self.notify = False
        self.tests = {}
        self.texts = {"planovo": {}, "donor": {"t0": {"locale": "ru", "description": "Другое", "feedbackEmail": FEEDBACK}}}
        self.review = {"planovo": {}, "donor": dict(PRIVATE)}
        self.changes = []
        self.refuse = 0
        self.stranger = 0

    def answer(self, method, path, query, body):
        item = lambda kind, key, attributes: {"type": kind, "id": key, "attributes": attributes}
        data = (body or {}).get("data", {})
        new = data.get("attributes", {}) if isinstance(data, dict) else {}
        if method != "GET":
            self.changes.append(f"{method} {path}")
        parts = path.strip("/").split("/")
        if path == "/apps":
            return [item("apps", "donor" if "personalka" in query["filter[bundleId]"] else "planovo", {})]
        if parts[0] == "apps" and parts[2] == "betaAppLocalizations":
            return [item("betaAppLocalizations", k, v) for k, v in self.texts[parts[1]].items()]
        if parts[0] == "apps" and parts[2] == "betaAppReviewDetail":
            return item("betaAppReviewDetails", parts[1], self.review[parts[1]])
        if path == "/betaAppLocalizations":
            self.texts["planovo"]["t1"] = new
            return item("betaAppLocalizations", "t1", new)
        if parts[0] == "betaAppReviewDetails":
            assert parts[1] == "planovo", "сведения «Персоналки» только читаются"
            self.review["planovo"].update(new)
            return item("betaAppReviewDetails", "planovo", self.review["planovo"])
        if path == "/betaGroups" and method == "GET":
            return [item("betaGroups", k, v) for k, v in self.groups.items()]
        if path == "/betaGroups":
            self.groups["out"], self.in_groups["out"] = dict(new, isInternalGroup=False), []
            return item("betaGroups", "out", self.groups["out"])
        if parts[0] == "betaGroups" and method == "PATCH":
            self.groups[parts[1]].update(new, publicLink=LINK)
            return item("betaGroups", parts[1], self.groups[parts[1]])
        if parts[0] == "betaGroups" and parts[2:] == ["relationships", "builds"]:
            if method == "POST":
                self.in_groups[parts[1]] += [x["id"] for x in data]
                return None
            return [{"type": "builds", "id": x} for x in self.in_groups[parts[1]]]
        if parts[0] == "betaGroups" and parts[2:] == ["relationships", "betaTesters"]:
            return [{"type": "betaTesters", "id": "p1"}]
        build = item("builds", "b1", {"version": "1200", "uploadedDate": "2026-12-29T10:00:00-08:00", "expirationDate": "2027-03-29T10:00:00-08:00",
                                      "processingState": "VALID"})
        if path == "/builds":
            here = query.get("filter[version]", "1200") == "1200" and "b1" in self.in_groups.get(query.get("filter[betaGroups]", "in"), [])
            return [build] if here else []
        if parts[0] == "builds" and parts[2] == "preReleaseVersion":
            return item("preReleaseVersions", "v1", {"version": VERSION})
        if parts[0] == "builds" and parts[2] == "buildBetaDetail":
            return item("buildBetaDetails", "d1", {"internalBuildState": "IN_BETA_TESTING", "externalBuildState": self.state, "autoNotifyEnabled": self.notify})
        if parts[0] == "buildBetaDetails":
            self.notify = new["autoNotifyEnabled"]
            return item("buildBetaDetails", "d1", new)
        if parts[0] == "builds" and parts[2] == "betaBuildLocalizations":
            return [item("betaBuildLocalizations", k, v) for k, v in self.tests.items()]
        if path == "/betaBuildLocalizations":
            self.tests["w1"] = new
            return item("betaBuildLocalizations", "w1", new)
        if path == "/betaAppReviewSubmissions":
            if self.refuse:
                self.refuse -= 1
                raise ValueError("Another build is in review")
            assert self.review["planovo"].get("contactPhone"), "без контактов Apple сборку не примет"
            self.state = "WAITING_FOR_BETA_REVIEW"
            return item("betaAppReviewSubmissions", "s1", {})
        raise KeyError(f"{method} {path}")


apple = Apple()


class Handler(BaseHTTPRequestHandler):
    def handle_any(self):
        url = urlparse(self.path)
        size = int(self.headers.get("Content-Length") or 0)
        body = json.loads(self.rfile.read(size)) if size else None
        try:
            if apple.stranger:
                apple.stranger -= 1
                raise PermissionError
            data = apple.answer(self.command, url.path, {k: v[0] for k, v in parse_qs(url.query).items()}, body)
            code, answer = (200, {"data": data}) if data is not None else (204, None)
        except PermissionError:
            code, answer = 401, {"errors": [{"code": "NOT_AUTHORIZED", "title": "Authentication credentials are missing or invalid."}]}
        except ValueError as e:
            code, answer = 422, {"errors": [{"code": "ENTITY_UNPROCESSABLE", "detail": str(e)}]}
        self.send_response(code)
        self.end_headers()
        if answer is not None:
            self.wfile.write(json.dumps(answer).encode())

    do_GET = do_POST = do_PATCH = handle_any

    def log_message(self, *args):
        pass


server = HTTPServer(("127.0.0.1", 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()
pem = lambda key: key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()).decode()
mine = rsa.generate_private_key(public_exponent=65537, key_size=2048)
PUBLIC = base64.b64encode(mine.public_key().public_bytes(serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo)).decode()
ENV = os.environ | {
    "ASC_API": f"http://127.0.0.1:{server.server_port}", "ASC_PAUSE": "0", "ASC_KEY_ID": "K", "ASC_ISSUER_ID": "I",
    "ASC_KEY_P8": pem(ec.generate_private_key(ec.SECP256R1())), "LINK_KEY": "", "NO_PROXY": "127.0.0.1", "no_proxy": "127.0.0.1",
}


def run(*args, code=0, **env):
    done = subprocess.run([sys.executable, str(SCRIPT), *args], capture_output=True, text=True, env=ENV | env)
    out = done.stdout + done.stderr
    assert done.returncode == code, f"{args}: код {done.returncode}\n{out}"
    for secret in (LINK, FEEDBACK, *PRIVATE.values()):
        assert secret not in out, f"{args}: в журнал попало личное"
    return out


# 1. Состояние и пробы ничего не меняют.
out = run("status")
assert "Групп: 1" in out and "контакты — нет" in out and "на проверку Apple не отправлена" in out, out
assert "открывать сборку некому" in run("people", VERSION, "1200")
out = run("invite", "--dry")
assert out.count("сделал бы") == 8 and "на проверку Apple" in out, out
assert apple.changes == [], apple.changes

# Случайный отказ в доступе — повтор; ключ и правда не подходит — ошибка, а не бесконечные попытки.
apple.stranger = 2
assert "Групп: 1" in run("status") and apple.stranger == 0
apple.stranger = 99
assert "NOT_AUTHORIZED" in run("status", code=1)
apple.stranger = 0

# 2. Приглашение: Apple с первого раза не берёт — повторяем; группа, сборка, ссылка с пределом, сведения «Персоналки» целы.
apple.refuse = 1
out = run("invite", VERSION, "1200", LINK_KEY=PUBLIC)
group = apple.groups["out"]
assert group["publicLinkEnabled"] and group["publicLinkLimitEnabled"] and group["publicLinkLimit"] == 10, group
assert apple.in_groups == {"in": ["b1"], "out": ["b1"]} and apple.notify and apple.state == "WAITING_FOR_BETA_REVIEW"
assert apple.review["planovo"] | PRIVATE == apple.review["planovo"] and apple.review["planovo"]["demoAccountRequired"] is False
assert apple.review["donor"] == PRIVATE and apple.texts["planovo"]["t1"]["feedbackEmail"] == FEEDBACK
secret = base64.b64decode(re.search(r"зашифрована: (\S+)", out).group(1))
oaep = padding.OAEP(mgf=padding.MGF1(hashes.SHA256()), algorithm=hashes.SHA256(), label=None)
assert mine.decrypt(secret, oaep).decode() == LINK

# 3. «Что проверить» — заметки к выпуску без разметки и в пределах Apple.
text = apple.tests["w1"]["whatsNew"]
assert text.startswith(NOTES.read_text(encoding="utf-8").split("\n")[0].lstrip("# ")) and len(text) <= 4000
assert "**" not in text and "`" not in text and "\n  " not in text, text

# 4. Повтор ничего не дублирует, следующая версия открывается сама той же командой.
before = list(apple.changes)
run("invite", VERSION, "1200")
apple.state = "IN_BETA_TESTING"
assert "у людей" in run("people", VERSION, "1200")
assert apple.changes == before, apple.changes[len(before):]

# 5. Отказ Apple — ошибка её словами.
apple.state, apple.refuse = "READY_FOR_BETA_SUBMISSION", 99
assert "Another build is in review" in run("people", VERSION, "1200", code=1)
apple.state = "BETA_REJECTED"
assert "Apple отклонила" in run("people", VERSION, "1200", code=1)
print("testflight.py: всё верно")
