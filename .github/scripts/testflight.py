"""TestFlight по ключу App Store Connect API (этап 14, docs/plan.md).

Команды:
  expiry                      — сколько дней осталось до конца срока последней сборки в TestFlight (печатает число;
                                сборок нет — 0). Нужна ли пересборка по расписанию — решает workflow.
  distribute <версия> <номер> — дождаться, пока Apple обработает сборку (до 40 минут), и добавить её во внутреннюю
                                группу TestFlight (имя — TESTFLIGHT_GROUP, по умолчанию «Семья»). Если группа сама
                                раздаёт новые сборки, повторное добавление ничего не меняет.

Окружение: ASC_KEY_ID, ASC_ISSUER_ID, ASC_KEY_P8 (текст ключа .p8); BUNDLE_ID (по умолчанию com.akenory.planovo).
Нужны pyjwt и cryptography.
"""
import datetime
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

import jwt

API = "https://api.appstoreconnect.apple.com/v1"
BUNDLE_ID = os.environ.get("BUNDLE_ID", "com.akenory.planovo")
GROUP = os.environ.get("TESTFLIGHT_GROUP") or "Семья"


def token() -> str:
    now = int(time.time())
    payload = {"iss": os.environ["ASC_ISSUER_ID"], "iat": now, "exp": now + 900, "aud": "appstoreconnect-v1"}
    return jwt.encode(payload, os.environ["ASC_KEY_P8"], algorithm="ES256",
                      headers={"kid": os.environ["ASC_KEY_ID"], "typ": "JWT"})


def call(method: str, path: str, params: dict | None = None, body: dict | None = None):
    url = API + path + ("?" + urllib.parse.urlencode(params) if params else "")
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={
        "Authorization": f"Bearer {token()}", "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        raw = resp.read()
        return json.loads(raw) if raw else None


def app_id() -> str:
    apps = call("GET", "/apps", {"filter[bundleId]": BUNDLE_ID, "limit": 1})["data"]
    if not apps:
        raise SystemExit(f"Приложения {BUNDLE_ID} нет в App Store Connect")
    return apps[0]["id"]


def expiry() -> None:
    builds = call("GET", "/builds", {"filter[app]": app_id(), "sort": "-uploadedDate", "limit": 1})["data"]
    if not builds:
        print(0)
        return
    attrs = builds[0]["attributes"]
    if attrs.get("expired"):
        print(0)
        return
    ends = datetime.datetime.fromisoformat(attrs["expirationDate"].replace("Z", "+00:00"))
    print(max(0, (ends - datetime.datetime.now(datetime.timezone.utc)).days))


def distribute(version: str, number: str) -> None:
    app = app_id()
    groups = call("GET", f"/apps/{app}/betaGroups", {"limit": 200})["data"]
    group = next((g for g in groups if g["attributes"]["name"] == GROUP), None)
    if group is None:
        names = ", ".join(g["attributes"]["name"] for g in groups) or "нет"
        raise SystemExit(f"Нет группы TestFlight «{GROUP}» (есть: {names})")
    deadline = time.time() + 40 * 60
    build = None
    while time.time() < deadline:
        found = call("GET", "/builds", {"filter[app]": app, "filter[version]": number,
                                        "filter[preReleaseVersion.version]": version, "limit": 1})["data"]
        state = found[0]["attributes"]["processingState"] if found else "ещё не видна"
        print(f"Сборка {version} ({number}): {state}", flush=True)
        if found and state == "VALID":
            build = found[0]
            break
        if found and state in ("FAILED", "INVALID"):
            raise SystemExit(f"Apple не приняла сборку {version} ({number}): {state}")
        time.sleep(60)
    if build is None:
        raise SystemExit(f"Сборка {version} ({number}) не обработана за 40 минут — добавьте её в группу «{GROUP}» вручную")
    try:
        call("POST", f"/betaGroups/{group['id']}/relationships/builds",
             body={"data": [{"type": "builds", "id": build["id"]}]})
    except urllib.error.HTTPError as e:
        if e.code != 409:  # 409 — уже в группе
            raise
    print(f"::notice title=iPhone: TestFlight::Сборка {version} ({number}) — в группе «{GROUP}»: "
          "у тестировщиков она появится в TestFlight (с «Автообновлениями» — поставится сама)")


if __name__ == "__main__":
    command = sys.argv[1] if len(sys.argv) > 1 else ""
    if command == "expiry":
        expiry()
    elif command == "distribute" and len(sys.argv) == 4:
        distribute(sys.argv[2], sys.argv[3])
    else:
        raise SystemExit(__doc__)
