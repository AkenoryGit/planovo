"""TestFlight по ключу App Store Connect API (этап 14, docs/plan.md).

Команды:
  expiry                      — сколько дней осталось до конца срока последней сборки в TestFlight (печатает число;
                                сборок нет — 0). Нужна ли пересборка по расписанию — решает workflow.
  distribute <версия> <номер> — дождаться, пока Apple обработает сборку и она станет готова к тестированию
                                (до 40 минут), и добавить её во внутреннюю группу TestFlight (имя — TESTFLIGHT_GROUP,
                                по умолчанию «Семья»). Уже в группе или группа сама получает все сборки — не добавляем.
                                Нет ответа про шифрование — отвечаем «не использует» (как ITSAppUsesNonExemptEncryption).
                                Ошибка Apple — в отметке «iPhone: ответ Apple» (код и текст Apple).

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


class ApiError(Exception):
    """Ответ App Store Connect с ошибкой: код HTTP и что написала Apple (коды и тексты из `errors`)."""

    def __init__(self, status: int, detail: str):
        super().__init__(f"HTTP {status}: {detail}")
        self.status = status
        self.detail = detail


def call(method: str, path: str, params: dict | None = None, body: dict | None = None):
    url = API + path + ("?" + urllib.parse.urlencode(params) if params else "")
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={
        "Authorization": f"Bearer {token()}", "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        text = e.read().decode("utf-8", errors="replace")
        try:
            errors = json.loads(text).get("errors", [])
            text = "; ".join(f"{x.get('code')}: {x.get('detail') or x.get('title')}" for x in errors) or text
        except ValueError:
            pass
        raise ApiError(e.code, " ".join(text.split())[:500]) from None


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


def fail(message: str) -> None:
    """Ошибка — отметкой в итогах запуска (видно без журнала) и выход с кодом 1."""
    print(f"::error title=iPhone: ответ Apple::{message}", flush=True)
    raise SystemExit(message)


def in_group(build_id: str, group_id: str) -> bool:
    """Есть ли сборка в группе. Не смогли спросить — считаем, что нет (тогда просто добавляем)."""
    try:
        found = call("GET", "/builds", {"filter[id]": build_id, "filter[betaGroups]": group_id, "limit": 1})["data"]
    except ApiError as e:
        print(f"Не удалось проверить, в группе ли сборка: {e}", flush=True)
        return False
    return bool(found)


def distribute(version: str, number: str) -> None:
    app = app_id()
    groups = call("GET", f"/apps/{app}/betaGroups", {"limit": 200})["data"]
    group = next((g for g in groups if g["attributes"]["name"] == GROUP), None)
    if group is None:
        names = ", ".join(g["attributes"]["name"] for g in groups) or "нет"
        fail(f"Нет группы TestFlight «{GROUP}» (есть: {names})")
    deadline = time.time() + 40 * 60
    done = f"::notice title=iPhone: TestFlight::Сборка {version} ({number}) — в группе «{GROUP}»: " \
           "у тестировщиков она появится в TestFlight (с «Автообновлениями» — поставится сама)"

    # 1. Apple обрабатывает загруженную сборку (processingState → VALID).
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
            fail(f"Apple не приняла сборку {version} ({number}): {state}")
        time.sleep(60)
    if build is None:
        fail(f"Сборка {version} ({number}) не обработана за 40 минут — добавьте её в группу «{GROUP}» вручную")
    build_id = build["id"]

    # 2. Готова ли к тестированию (internalBuildState): после VALID Apple ещё какое-то время её готовит,
    #    а без ответа про шифрование сборка ждёт его вечно.
    compliance_sent = False
    while True:
        detail = call("GET", f"/builds/{build_id}/buildBetaDetail")["data"]["attributes"]
        internal = detail.get("internalBuildState")
        print(f"Сборка {version} ({number}) для тестировщиков: {internal}", flush=True)
        if internal in ("READY_FOR_BETA_TESTING", "IN_BETA_TESTING"):
            break
        if internal == "MISSING_EXPORT_COMPLIANCE" and not compliance_sent:
            # Как ITSAppUsesNonExemptEncryption = NO в Info.plist: только HTTPS системы, своего шифрования нет.
            call("PATCH", f"/builds/{build_id}", body={"data": {
                "type": "builds", "id": build_id, "attributes": {"usesNonExemptEncryption": False}}})
            compliance_sent = True
            print("Ответ про шифрование: не использует (как в Info.plist)", flush=True)
        elif internal in ("PROCESSING_EXCEPTION", "EXPIRED"):
            fail(f"Сборка {version} ({number}) не готова к тестированию: {internal}")
        if time.time() >= deadline:
            fail(f"Сборка {version} ({number}) за 40 минут не стала готова к тестированию ({internal}) — "
                 f"App Store Connect → Planovo → TestFlight → сборка")
        time.sleep(60)

    # 3. В группу. Группа сама получает все сборки или сборка уже там — ничего не делаем.
    attrs = group["attributes"]
    if attrs.get("isInternalGroup") and attrs.get("hasAccessToAllBuilds"):
        print(f"Группа «{GROUP}» сама получает все сборки — добавлять не нужно", flush=True)
        print(done)
        return
    last = None
    for attempt in range(1, 6):
        if in_group(build_id, group["id"]):
            print(done)
            return
        try:
            call("POST", f"/betaGroups/{group['id']}/relationships/builds",
                 body={"data": [{"type": "builds", "id": build_id}]})
            print(done)
            return
        except ApiError as e:
            if e.status == 409:  # уже в группе
                print(done)
                return
            if e.status != 422:
                fail(f"Сборка {version} ({number}) не добавлена в «{GROUP}»: {e}")
            last = e
            print(f"Попытка {attempt}: Apple отказала ({e}) — через минуту ещё раз", flush=True)
            time.sleep(60)
    if in_group(build_id, group["id"]):
        print(done)
        return
    fail(f"Сборка {version} ({number}) не добавлена в «{GROUP}» — {last}. "
         f"App Store Connect → Planovo → TestFlight → сборка → «+» у групп")


if __name__ == "__main__":
    command = sys.argv[1] if len(sys.argv) > 1 else ""
    if command == "expiry":
        expiry()
    elif command == "distribute" and len(sys.argv) == 4:
        distribute(sys.argv[2], sys.argv[3])
    else:
        raise SystemExit(__doc__)
