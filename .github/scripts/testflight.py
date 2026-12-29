"""TestFlight по ключу App Store Connect API (этап 14, docs/plan.md; внешние тестировщики — этап 26).

Команды:
  expiry                      — сколько дней осталось до конца срока последней сборки в TestFlight (печатает число;
                                сборок нет — 0). Нужна ли пересборка по расписанию — решает workflow.
  distribute <версия> <номер> — дождаться, пока Apple обработает сборку и она станет готова к тестированию
                                (до 40 минут), и добавить её во внутреннюю группу TestFlight (имя — TESTFLIGHT_GROUP,
                                по умолчанию «Семья»). Уже в группе или группа сама получает все сборки — не добавляем.
                                Нет ответа про шифрование — отвечаем «не использует» (как ITSAppUsesNonExemptEncryption).
                                Ошибка Apple — в отметке «iPhone: ответ Apple» (код и текст Apple).
  people <версия> <номер>     — открыть сборку внешним тестировщикам (людям не из семьи): «Что проверить» — из
                                release-notes/v<версия>.md, проверка Apple, внешние группы, уведомление. Внешних групп
                                нет — ничего не делает. Повторять можно: сделанное пропускается.
  invite [<версия> <номер>]   — один раз, чтобы позвать первого человека не из семьи: сведения для проверки Apple (чего
                                нет — как у «Персоналки»), внешняя группа «Тестировщики», сборка в ней (без номера —
                                последняя) и ссылка-приглашение.
  status                      — что сейчас в TestFlight. Только чтение.
  С --dry команды people и invite ничего не меняют, только печатают, что сделали бы.

Репозиторий открытый, журнал запуска видят все: имена, почты, телефоны и ссылка-приглашение не печатаются. Ссылка нужна
сразу — LINK_KEY (открытый ключ RSA, PEM в base64): тогда она печатается зашифрованной.

Окружение: ASC_KEY_ID, ASC_ISSUER_ID, ASC_KEY_P8 (текст ключа .p8); BUNDLE_ID (по умолчанию com.akenory.planovo).
Нужны pyjwt и cryptography. Проверка без Apple — test_testflight.py.
"""
import base64
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

import jwt

API = os.environ.get("ASC_API", "https://api.appstoreconnect.apple.com/v1")
BUNDLE_ID = os.environ.get("BUNDLE_ID", "com.akenory.planovo")
GROUP = os.environ.get("TESTFLIGHT_GROUP") or "Семья"
PAUSE = float(os.environ.get("ASC_PAUSE", 60))

# Внешние тестировщики: группа, сколько человек пустит ссылка, откуда взять контакты для проверки Apple.
OUTSIDE_GROUP = "Тестировщики"
LINK_LIMIT = 10
DONOR_BUNDLE_ID = "com.akenory.personalka"
NOTES = Path(__file__).resolve().parents[2] / "release-notes"
ABOUT = (
    "Planovo — бюджет по дням: показывает, сколько денег будет в каждый день вперёд, с учётом зарплат, платежей и "
    "покупок. Входить не нужно: бюджет хранится на вашем телефоне. Начните с нуля или попробуйте на примере "
    "выдуманной семьи. Нашли ошибку или что-то неудобно — сделайте снимок экрана и отправьте отзыв прямо из него."
)
REVIEW_NOTES = (
    "Planovo is a day-by-day family budget planner in Russian. No sign-in is required. On the first screen tap "
    "«Попробовать на примере» (Try the example) to open a demo budget, or «Начать с нуля» (Start from scratch). "
    "Sign-in by an email code or Apple is optional and is only used to share one budget within a family."
)
STATES = {
    "READY_FOR_BETA_SUBMISSION": "на проверку Apple не отправлена",
    "WAITING_FOR_BETA_REVIEW": "ждёт проверки Apple",
    "IN_BETA_REVIEW": "Apple проверяет",
    "BETA_APPROVED": "Apple одобрила",
    "READY_FOR_BETA_TESTING": "готова, людям ещё не открыта",
    "IN_BETA_TESTING": "у людей",
    "BETA_REJECTED": "Apple отклонила",
    "MISSING_EXPORT_COMPLIANCE": "нет ответа о шифровании",
    "EXPIRED": "срок вышел",
    "PROCESSING": "обрабатывается",
    "PROCESSING_EXCEPTION": "Apple не смогла обработать",
}


def token() -> str:
    # Минута назад: часы машины могут спешить, а подпись «из будущего» Apple не принимает.
    now = int(time.time()) - 60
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
    """Запрос к App Store Connect. Повторяются: чтение — при сбое связи или у Apple; любой запрос — когда Apple его не
    выполняла: «слишком часто» и 401 (бывает посреди удачных запросов с тем же ключом; повтор — с новой подписью)."""
    url = API + path + ("?" + urllib.parse.urlencode(params) if params else "")
    data = json.dumps(body).encode() if body is not None else None
    for attempt in range(1, 5):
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
            failure = ApiError(e.code, " ".join(text.split())[:500])
            again = e.code in (401, 429) or (e.code >= 500 and method == "GET")
        except OSError as e:
            failure = ApiError(0, f"нет связи ({type(e).__name__})")
            again = method == "GET"
        if not again or attempt == 4:
            raise failure from None
        time.sleep(PAUSE / 6 * attempt)


def app_id(bundle: str = BUNDLE_ID) -> str:
    apps = call("GET", "/apps", {"filter[bundleId]": bundle, "limit": 1})["data"]
    if not apps:
        raise SystemExit(f"Приложения {bundle} нет в App Store Connect")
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
        time.sleep(PAUSE)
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
        time.sleep(PAUSE)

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
            time.sleep(PAUSE)
    if in_group(build_id, group["id"]):
        print(done)
        return
    fail(f"Сборка {version} ({number}) не добавлена в «{GROUP}» — {last}. "
         f"App Store Connect → Planovo → TestFlight → сборка → «+» у групп")


# ---------- Внешние тестировщики (этап 26) ----------

def is_outside(group: dict) -> bool:
    return not group["attributes"].get("isInternalGroup")


def newest(app: str) -> tuple[str, str]:
    """Версия и номер последней сборки."""
    builds = call("GET", "/builds", {"filter[app]": app, "sort": "-uploadedDate", "limit": 1})["data"]
    if not builds:
        fail("Сборок в TestFlight нет")
    version = call("GET", f"/builds/{builds[0]['id']}/preReleaseVersion")["data"]["attributes"]["version"]
    return version, builds[0]["attributes"]["version"]


def groups_of(app: str) -> list[dict]:
    return call("GET", "/betaGroups", {"filter[app]": app, "limit": 50})["data"]


def status() -> None:
    """Последние сборки, группы и сведения для проверки Apple — без имён, почт и ссылок."""
    app = app_id()
    print("Сборки, новые сверху:")
    for b in call("GET", "/builds", {"filter[app]": app, "sort": "-uploadedDate", "limit": 4})["data"]:
        a = b["attributes"]
        version = call("GET", f"/builds/{b['id']}/preReleaseVersion")["data"]["attributes"]["version"]
        detail = call("GET", f"/builds/{b['id']}/buildBetaDetail")["data"]["attributes"]
        inside, outside = (STATES.get(detail.get(k), detail.get(k)) for k in ("internalBuildState", "externalBuildState"))
        print(f"  {version} ({a['version']}) · загружена {a['uploadedDate'][:16]} · до {(a.get('expirationDate') or '')[:10]}"
              f" · {a['processingState']} · внутри: {inside} · снаружи: {outside}")
    groups = groups_of(app)
    print(f"Групп: {len(groups)}")
    for i, g in enumerate(groups, 1):
        a = g["attributes"]
        people, builds = (call("GET", f"/betaGroups/{g['id']}/relationships/{what}", {"limit": 200})["data"]
                          for what in ("betaTesters", "builds"))
        print(f"  группа {i}: {'внешняя' if is_outside(g) else 'внутренняя'} · людей {len(people)} · сборок {len(builds)}"
              f" · все сборки сами: {'да' if a.get('hasAccessToAllBuilds') else 'нет'}"
              f" · вход по ссылке: {'да' if a.get('publicLinkEnabled') else 'нет'}")
    texts = [x["attributes"] for x in call("GET", f"/apps/{app}/betaAppLocalizations")["data"]]
    review = call("GET", f"/apps/{app}/betaAppReviewDetail")["data"]["attributes"]
    filled = {
        "описание": any(x.get("description") for x in texts),
        "почта для отзывов": any(x.get("feedbackEmail") for x in texts),
        "контакты": all(review.get(k) for k in CONTACT),
        "пояснение": bool(review.get("notes")),
    }
    print("Для проверки Apple: " + " · ".join(f"{what} — {'есть' if there else 'нет'}" for what, there in filled.items()))


CONTACT = ("contactFirstName", "contactLastName", "contactPhone", "contactEmail")


def whats_new(version: str) -> str:
    """«Что проверить» для TestFlight: заметки к выпуску без разметки, не длиннее 4000 знаков (предел Apple)."""
    file = NOTES / f"v{version}.md"
    if not file.exists():
        fail(f"Нет release-notes/v{version}.md — нечего написать тестировщикам")
    text = file.read_text(encoding="utf-8")
    text = re.sub(r"(?m)^#+\s*", "", text)
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", text)
    text = re.sub(r"\*\*|`", "", text)
    text = re.sub(r"\n[ \t]+(?=\S)", " ", text)  # перенос внутри пункта списка
    text = re.sub(r"(?m)^(?![-\d])(.+)\n(?![-\d\n])", r"\1 ", text).strip()  # перенос внутри абзаца
    if len(text) <= 4000:
        return text
    return text[:4000].rsplit("\n", 1)[0].rstrip()


class Outside:
    """Сборка — внешним тестировщикам. dry — только показать, что изменилось бы."""

    def __init__(self, dry: bool = False):
        self.dry = dry
        self.app = app_id()

    def change(self, what: str, method: str, path: str, body: dict) -> dict | None:
        answer = None if self.dry else call(method, path, body=body)
        print(f"  {'сделал бы' if self.dry else 'сделано'}: {what}", flush=True)
        return answer

    def state(self, build_id: str) -> str:
        return call("GET", f"/builds/{build_id}/buildBetaDetail")["data"]["attributes"].get("externalBuildState") or "PROCESSING"

    def ready(self, version: str, number: str) -> tuple[str, str]:
        """Ждёт, пока Apple обработает сборку (до 40 минут): номер у Apple и состояние снаружи."""
        name = f"{version} ({number})"
        for _ in range(40):
            found = call("GET", "/builds", {"filter[app]": self.app, "filter[version]": number,
                                            "filter[preReleaseVersion.version]": version, "limit": 1})["data"]
            done = found[0]["attributes"]["processingState"] if found else "ещё не видна"
            if done in ("FAILED", "INVALID"):
                fail(f"Apple не приняла сборку {name}: {done}")
            if done == "VALID":
                state = self.state(found[0]["id"])
                if state in ("BETA_REJECTED", "MISSING_EXPORT_COMPLIANCE", "EXPIRED", "PROCESSING_EXCEPTION"):
                    fail(f"Сборка {name} не для людей: {STATES[state]}")
                if state != "PROCESSING":
                    return found[0]["id"], state
            if self.dry:
                fail(f"Сборка {name} не готова: {done}")
            print(f"Сборка {name}: {done}", flush=True)
            time.sleep(PAUSE)
        fail(f"Сборка {name} не обработана за 40 минут — перезапустите это задание")

    def tell(self, build_id: str, text: str) -> None:
        there = call("GET", f"/builds/{build_id}/betaBuildLocalizations")["data"]
        for one in there:
            if one["attributes"].get("whatsNew") != text:
                self.change("«Что проверить»", "PATCH", f"/betaBuildLocalizations/{one['id']}", {"data": {
                    "type": "betaBuildLocalizations", "id": one["id"], "attributes": {"whatsNew": text}}})
        if not there:
            self.change("«Что проверить»", "POST", "/betaBuildLocalizations", {"data": {
                "type": "betaBuildLocalizations", "attributes": {"locale": "ru", "whatsNew": text},
                "relationships": {"build": {"data": {"type": "builds", "id": build_id}}}}})

    def notify(self, build_id: str) -> None:
        detail = call("GET", f"/builds/{build_id}/buildBetaDetail")["data"]
        if not detail["attributes"].get("autoNotifyEnabled"):
            self.change("уведомление людям, как только сборка доступна", "PATCH", f"/buildBetaDetails/{detail['id']}", {"data": {
                "type": "buildBetaDetails", "id": detail["id"], "attributes": {"autoNotifyEnabled": True}}})

    def submit(self, build_id: str) -> None:
        """На проверку Apple. Пока там другая сборка этой версии, эту не возьмут — повторяем до получаса."""
        for attempt in range(1, 7):
            try:
                self.change("на проверку Apple", "POST", "/betaAppReviewSubmissions", {"data": {
                    "type": "betaAppReviewSubmissions",
                    "relationships": {"build": {"data": {"type": "builds", "id": build_id}}}}})
                return
            except ApiError as e:
                if self.state(build_id) != "READY_FOR_BETA_SUBMISSION":  # отправлена, а ответ потерялся
                    return
                if attempt == 6:
                    fail(f"Apple не взяла сборку на проверку: {e}. Людям она не открыта — перезапустите это задание позже")
                print(f"  Apple не взяла: {e} — повторю", flush=True)
                time.sleep(PAUSE * 5)

    def open(self, version: str, number: str, groups: list[dict] | None = None) -> None:
        """Весь выпуск сборки людям. Внешних групп нет — ничего не делает."""
        groups = [g for g in groups_of(self.app) if is_outside(g)] if groups is None else groups
        if not groups:
            print("Внешних групп в TestFlight нет — открывать сборку некому")
            return
        text = whats_new(version)
        build_id, state = self.ready(version, number)
        self.tell(build_id, text)
        self.notify(build_id)
        if state == "READY_FOR_BETA_SUBMISSION":
            self.submit(build_id)
        for i, group in enumerate(groups, 1):
            if not group["id"] or not in_group(build_id, group["id"]):
                self.change(f"сборка — внешней группе {i}", "POST", f"/betaGroups/{group['id']}/relationships/builds",
                            {"data": [{"type": "builds", "id": build_id}]})
        if self.dry:
            print(f"Сборка {version} ({number}): проба, ничего не изменено")
            return
        for _ in range(5):
            state = self.state(build_id)
            if state == "IN_BETA_TESTING":
                break
            time.sleep(PAUSE)
        tail = "" if state == "IN_BETA_TESTING" else ". Одобрит — TestFlight сам пришлёт людям уведомление"
        print(f"::notice title=iPhone: тестировщики::Сборка {version} ({number}): {STATES.get(state, state)}{tail}")

    def details(self) -> None:
        """Сведения для проверки Apple. Заполненное не трогаем; контакты и почта — как у «Персоналки»."""
        donor = app_id(DONOR_BUNDLE_ID)
        email = next((x["attributes"]["feedbackEmail"] for x in call("GET", f"/apps/{donor}/betaAppLocalizations")["data"]
                      if x["attributes"].get("feedbackEmail")), None)
        there = call("GET", f"/apps/{self.app}/betaAppLocalizations")["data"]
        for one in there or [None]:
            old = one["attributes"] if one else {}
            new = {k: v for k, v in (("description", ABOUT), ("feedbackEmail", email)) if v and not old.get(k)}
            if one and new:
                self.change("описание для тестировщиков и почта для отзывов", "PATCH", f"/betaAppLocalizations/{one['id']}", {
                    "data": {"type": "betaAppLocalizations", "id": one["id"], "attributes": new}})
            elif new:
                self.change("описание для тестировщиков и почта для отзывов", "POST", "/betaAppLocalizations", {"data": {
                    "type": "betaAppLocalizations", "attributes": {"locale": "ru", **new},
                    "relationships": {"app": {"data": {"type": "apps", "id": self.app}}}}})
        mine = call("GET", f"/apps/{self.app}/betaAppReviewDetail")["data"]
        theirs = call("GET", f"/apps/{donor}/betaAppReviewDetail")["data"]["attributes"]
        new = {k: theirs[k] for k in CONTACT if theirs.get(k) and not mine["attributes"].get(k)}
        if not mine["attributes"].get("notes"):
            new |= {"notes": REVIEW_NOTES, "demoAccountRequired": False}
        if new:
            self.change("контакты и пояснение для проверки Apple", "PATCH", f"/betaAppReviewDetails/{mine['id']}", {
                "data": {"type": "betaAppReviewDetails", "id": mine["id"], "attributes": new}})

    def invite(self, version: str | None = None, number: str | None = None) -> None:
        if not (version and number):
            version, number = newest(self.app)
        self.details()
        group = next((g for g in groups_of(self.app) if is_outside(g)), None)
        if group is None:
            made = self.change(f"внешняя группа «{OUTSIDE_GROUP}»", "POST", "/betaGroups", {"data": {
                "type": "betaGroups", "attributes": {"name": OUTSIDE_GROUP, "feedbackEnabled": True},
                "relationships": {"app": {"data": {"type": "apps", "id": self.app}}}}})
            group = made["data"] if made else {"id": "", "attributes": {}}
        self.open(version, number, [group])
        # Ссылка — последней: Apple даёт её группе, в которой есть сборка. Откажет — повторить, когда сборку одобрят.
        if not group["attributes"].get("publicLinkEnabled"):
            made = self.change(f"ссылка-приглашение, не больше {LINK_LIMIT} человек", "PATCH", f"/betaGroups/{group['id']}", {"data": {
                "type": "betaGroups", "id": group["id"], "attributes": {
                    "publicLinkEnabled": True, "publicLinkLimitEnabled": True, "publicLinkLimit": LINK_LIMIT}}})
            group = made["data"] if made else group
        show_link(group["attributes"].get("publicLink"))


def show_link(link: str | None) -> None:
    """Ссылка — только зашифрованной: журнал видят все."""
    key = os.environ.get("LINK_KEY")
    if not link:
        print("Ссылки-приглашения пока нет")
    elif not key:
        print("Ссылка-приглашение: App Store Connect → Planovo → TestFlight → внешняя группа → «Тестировщики»")
    else:
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import padding
        secret = serialization.load_pem_public_key(base64.b64decode(key)).encrypt(
            link.encode(), padding.OAEP(mgf=padding.MGF1(hashes.SHA256()), algorithm=hashes.SHA256(), label=None))
        print("Ссылка-приглашение, зашифрована:", base64.b64encode(secret).decode())


if __name__ == "__main__":
    args = [a for a in sys.argv[1:] if a != "--dry"]
    dry = "--dry" in sys.argv
    command = args[0] if args else ""
    try:
        if command == "expiry":
            expiry()
        elif command == "status":
            status()
        elif command == "distribute" and len(args) == 3:
            distribute(args[1], args[2])
        elif command == "people" and len(args) == 3:
            Outside(dry).open(args[1], args[2])
        elif command == "invite" and len(args) in (1, 3):
            Outside(dry).invite(*args[1:])
        else:
            raise SystemExit(__doc__)
    except ApiError as error:
        fail(str(error))
