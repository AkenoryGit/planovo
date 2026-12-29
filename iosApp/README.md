# Planovo для iPhone

Новые версии собирает и выгружает в TestFlight GitHub — Mac для этого не нужен (раздел «TestFlight», «Каждая
версия»). Mac — для симулятора, своего iPhone по кабелю и ручной выгрузки, если GitHub недоступен.

Всё приложение — общий код Kotlin (модули `core`, `client`, `data`, `ui`); здесь только оболочка Xcode:
`iOSApp.swift` (запуск, пуши), `ContentView.swift` (окно с экранами Compose), значок, экран запуска, права.
Kotlin-часть собирает фаза «Compile Kotlin Framework» (`./gradlew -Pplanovo.iosOnly=true :ui:embedAndSignAppleFrameworkForXcode`),
номер сборки — фаза «Build Number» (1000 + число коммитов в git: каждая новая сборка — больше прежней; 1000 — потому что 03.12.2026 история началась заново).

## Симулятор

1. `cd ~/Planovo && git checkout main && git pull`
2. Первая сборка Kotlin после больших изменений — в Терминале (ошибки видно лучше):
   `./gradlew -Pplanovo.iosOnly=true :ui:linkDebugFrameworkIosSimulatorArm64`
3. Xcode → `iosApp/iosApp.xcodeproj` → вверху любой iPhone из «iOS Simulators» → ⌘R.

Крупный текст и тёмная тема — Xcode, панель отладки внизу → Environment Overrides.
«Вход с Apple» в симуляторе: сначала в самом симуляторе Настройки → «Вход на iPhone» (любой Apple ID) и `TEAM_ID`
(см. ниже) — без подписи командой Apple окно входа не откроется.

## Свой iPhone по кабелю

1. Xcode → Settings → Accounts → «+» → Apple ID (тот, что в Apple Developer).
2. В `Configuration/Config.xcconfig` — `TEAM_ID = …` (Team ID из Apple Developer → Membership; это не секрет:
   он есть в подписи любого приложения). Коммитить можно.
3. iPhone — кабелем к Mac, на iPhone: «Доверять этому компьютеру», Настройки → Конфиденциальность и безопасность →
   Режим разработчика → включить (iPhone перезагрузится).
4. Вверху Xcode — свой iPhone → ⌘R. Xcode сам заведёт идентификаторы приложения `com.akenory.planovo` и виджета
   `com.akenory.planovo.widget` (пуши, «Вход с Apple», общая папка `group.com.akenory.planovo`) и профили подписи —
   или возьмёт уже заведённые в Apple Developer → Identifiers.

## TestFlight — Марина ставит сама

Один раз:
1. appstoreconnect.apple.com → Приложения → «+» → Новое приложение: iOS, имя «Planovo», язык — русский,
   идентификатор пакета `com.akenory.planovo` (появится в списке после шага «Свой iPhone» или заведи его
   в Apple Developer → Identifiers), SKU — `planovo`.
2. Пользователи и доступ → «+» → Марина (её Apple ID), роль «Разработчик» или «Маркетинг» — она станет
   внутренним тестировщиком (без проверки Apple, сборка доступна сразу после обработки).

Каждая версия — сама, через GitHub, без Mac (этап 14, workflow «iPhone», `.github/workflows/ios.yml`; проверено
03.12.2026 на 0.12.0 (1004)):
- Выпуск версии (в `main` новый `versionName` в `version.properties` и есть `release-notes/vX.Y.Z.md`) — машина Mac
  GitHub собирает архив, подписывает по ключу App Store Connect API (секреты `ASC_KEY_ID`, `ASC_ISSUER_ID`,
  `ASC_KEY_P8`; сертификат на время сборки, потом отзывается) и выгружает в TestFlight (около 30 минут). Затем
  машина Linux ждёт, пока Apple обработает сборку (10–30 минут) и она станет готова к тестированию, и кладёт её во
  внутреннюю группу «Семья» (другое имя — переменная `TESTFLIGHT_GROUP` в Settings → Secrets and variables →
  Actions → Variables). У «Семьи» включена автоматическая раздача — Apple кладёт туда каждую сборку сама, скрипт
  только дожидается готовности. Итог — отметка «iPhone: TestFlight» у запуска, ошибка Apple — «iPhone: ответ Apple»
  (код и текст Apple).
- Вне выпуска — кнопкой: github.com/AkenoryGit/planovo → Actions → «iPhone» → Run workflow. С номером сборки в поле
  build — без сборки на Mac, только дождаться готовности и положить в группу (если в первый раз не вышло).
- Сборка отменилась со словами «not acquired by Runner» — у GitHub нет свободных Mac: той же кнопкой, в поле mac —
  `macos-26-intel` (запасная машина, 46 минут). Прежний запуск сначала должен закончиться, иначе новый ждёт его.
- Раз в неделю workflow смотрит срок последней сборки (живёт 90 дней) и, если осталось меньше 30 дней, пересобирает.
- Версия для людей — `versionName` из `version.properties` (одна с Android), номер сборки — 1000 + число коммитов + номер
  запуска. Статус «Готово к отправке» в App Store Connect — про проверку Apple для внешних тестировщиков;
  внутренней группе она не нужна: галочка у «Семья» — значит, сборка уже у Марины.
- У Марины: TestFlight → Planovo → «Автоматические обновления» — тогда новая версия ставится сама.

## TestFlight — человек не из семьи

Такому человеку нужна внешняя группа (этап 26): в аккаунт разработчика его не добавляют, он ставит приложение по ссылке.
- Один раз: Actions → «TestFlight» → Run workflow → `invite` на `main`. Заведёт группу «Тестировщики», возьмёт у
  «Персоналки» контакты для проверки Apple, отправит последнюю сборку на проверку и включит ссылку (до 10 человек). Ссылка —
  App Store Connect → Planovo → TestFlight → «Тестировщики»; в журнал она не печатается.
- Дальше каждая версия открывается группе сама — задание «Сборка — внешним тестировщикам» в «iPhone». Apple проверяет
  каждую версию, поэтому к тестировщику она приходит позже, чем к «Семье».
- Что сейчас в TestFlight — тот же workflow с `status`: только чтение, без имён и ссылок.

## TestFlight — вручную с Mac

Если GitHub недоступен:
1. Xcode → вверху «Any iOS Device (arm64)» → Product → Archive (Kotlin соберётся в Release — дольше, 5–10 минут).
2. Окно Organizer → Distribute App → **TestFlight & App Store** → Distribute. Шифрование — «нет» уже указано
   (`ITSAppUsesNonExemptEncryption`), отчёт о данных — `PrivacyInfo.xcprivacy`.
3. App Store Connect → Planovo → TestFlight → слева «Внутреннее тестирование» → «Семья» → «Сборки» → «+» —
   добавить новую (если у группы не включена автоматическая раздача).

Версия при сборке с Mac — `MARKETING_VERSION` в `Configuration/Config.xcconfig`, номер — 1000 + число коммитов.
Группа и тестировщики — App Store Connect на компьютере → Planovo → TestFlight → левая колонка
«Внутреннее тестирование» → «Семья»: вкладки «Сборки» и «Тестировщики» («+» — добавить человека).

## Вход

На iPhone — «Вход с Apple» (системная кнопка над входом по почте) или код на почту. Сервер проверяет подтверждение
Apple для приложения `com.akenory.planovo`. Apple отдаёт имя только при самом первом входе; если его нет —
«Ещё» → «Семья» → «Аккаунт» → «Как вас подписывать».

## Пуши

Тихие пуши «в семье есть новое» шлёт сервер напрямую в APNs (ключ — секреты GitHub `APNS_KEY`, `APNS_KEY_ID`,
`APNS_TEAM_ID`). Права приложения — `iosApp/iosApp.entitlements` (`aps-environment`: из Xcode — «песочница»,
в TestFlight Xcode сам ставит боевой). Проверяем на живом iPhone: закрыть Planovo, внести трату на Fold —
через несколько секунд данные уже на iPhone. Без пушей обмен идёт при открытии и, пока Planovo на экране,
за секунды по WebSocket.
