# Чек-лист приёмки версии 1 (ТЗ, раздел 13)

Версия 1 принята, когда отмечены все пункты. Пункты 1–10 проверяют автотесты (сборка на GitHub) и Дмитрий на своём Fold 8; пункт 11 — две недели жизни.

Обозначения: ✅ — проверено тестами; 📱 — осталось посмотреть на телефоне; ⏳ — ждёт времени.

Состояние на версию 0.7.0 (09.10.2026).

| # | Критерий | Тесты | Телефон |
|---|----------|-------|---------|
| 1 | После импорта таблицы остатки на конец каждого месяца (октябрь 2026 — декабрь 2027) совпадают с Excel до рубля | ✅ `GoldenExcelTest.everyDayBalanceMatchesExcel` (каждый день, не только конец месяца), `monthTotalsMatchExcel`; через базу — `RepositoryTest.forecastFromDatabaseMatchesExcel` | 📱 «Ещё» → «Отчёты» → сравнить конец месяцев с Excel |
| 2 | Трата вносится за 4 касания плюс ввод суммы; «Отменить» работает 5 секунд | ✅ «+» → статья → сумма → «Сохранить» = 3 касания + сумма (снимок `10-quick-add`); плашка «Отменить» держится 5 с (`PlanovoApp`, `delay(5_000)`) | 📱 внести трату, нажать «Отменить» |
| 3 | Свайп вправо отмечает план фактом; остаток на все будущие дни пересчитывается сразу | ✅ `EditsTest.markRuleOccurrenceDoneAndBack`, `EditsRepositoryTest.markDoneAndUndo`, `flowEmitsAfterEdit`; пересчёт 3 лет < 50 мс — `SpeedTest` | 📱 свайп вправо в ленте |
| 4 | Перенос одного вхождения меняет только его; правка правила «с даты» не трогает прошлые месяцы | ✅ `EditsTest.moveOccurrenceAndMoveBackRemovesException`, `amountThisTimeOnly`; `RuleEditingTest.changeFromDateSplitsRuleAndKeepsPast`, `futureEditsMoveToNewRulePastEditsStay`, `removeFutureKeepsPast`; `PlanEditsTest` (35 тестов) | 📱 перенести одно вхождение, поменять сумму «с даты» |
| 5 | Все 6 типов расписаний дают верные даты, включая 31-е в коротких месяцах и 29.02 | ✅ `ScheduleTest`: `monthlyOn31stFallsToLastDayOfShortMonths`, `lastDayOfMonthIncludingLeapFebruary`, `yearlyOn29FebruaryFallsTo28InCommonYears`, `weeklyOnSeveralDays`, `dailyAndEveryNDays`, переносы с выходных | — |
| 6 | Дно, «можно сверх плана» и «можно купить с» совпадают с ручным расчётом на 3 тестовых примерах | ✅ `ForecastTest`: три примера, посчитанные вручную (`example1…3`); на данных Дмитрия — `HomeGoldenTest.freeMoneyAndBottomAsInSpec`; покупки — `Stage6Test` | — |
| 7 | Корректировка счёта создаёт операцию на разницу, и прогноз сразу совпадает с банком. Категории и подкатегории создаются, правятся и удаляются без потери операций | ✅ `Stage6Test.adjustmentAnchorsBalance`, `oneAdjustmentPerDayEditAndDelete`, `EditsRepositoryTest.adjustmentAndUndo`; категории — `PlanEditsTest`, `EditsRepositoryTest.categoriesThroughDatabaseAndUndo`, `RepositoryTest.categoryWithOperationsCannotBeDeleted` (удаление статьи с операциями — только с переносом) | 📱 корректировка по банку; создать и удалить подкатегорию |
| 8 | Уведомления приходят в заданное время и открывают нужный экран; виджет показывает те же числа, что и главная | ✅ условия — `Stage7Test`; время — `SchedulerTest.nextTimeTodayOrTomorrow`; куда ведёт касание — `SchedulerTest.openRequestsRoundTrip`; виджет = главная — `WidgetModelTest.sameNumbersAsHome` | 📱 уведомление «Не отмечено» на время через 2 минуты; виджет рядом с главной |
| 9 | Резервная копия полностью восстанавливается на чистой установке; обновление поверх старой версии сохраняет все данные | ✅ `BackupsTest.savedCopyRestoresEverything`, `replacingSavesCurrentDataFirst`, `databaseCopiedBeforeMigration`; `RepositoryTest.everyKindOfDataSurvivesDatabase`; `MigrationTest` (каждая версия базы с переходом) | 📱 обновления 0.1 → 0.7 ставились поверх; восстановление на чистой установке — проверить один раз |
| 10 | Светлая и тёмная темы; шрифт 200% без обрезанных сумм; на Fold 8 правильно работают оба экрана и переход между ними | ✅ снимки `ScreensTest`: светлая и тёмная (`*-dark-*`), шрифт 200 % (`3x-font200-*`), узкий и широкий (`*-narrow`, `*-wide`); TalkBack читает суммы словами — `Stage8Test` | 📱 сложить/разложить на открытой карточке и в редакторе; шрифт 200 % в настройках телефона |
| 11 | Две недели ежедневного пользования без вылетов и потери данных | — | ⏳ Дмитрий, после 0.7.0 |

## Что осталось до 1.0

1. Дмитрий проходит пункты с 📱 (по 5–10 минут на пункт) и пишет замечания.
2. Правки по замечаниям — версии 0.7.x.
3. Две недели без вылетов и потери данных → версия 1.0.
