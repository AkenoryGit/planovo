package com.akenory.planovo.data

import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.Budget

/** Тестовые файлы Planovo. */
object TestFiles {
    fun resource(name: String): String =
        requireNotNull(TestFiles::class.java.getResource("/$name")) { "Нет файла $name" }.readText()

    /** Бюджет демо-семьи (выдуманный, по образцу таблицы «Финансы по дням») — как в тестах ядра. */
    fun golden(): Budget = PlanovoFile.decode(resource("golden/demo.planovo.json"))

    /** Всё, что умеет хранить Planovo: все расписания, подкатегория, исключения, покупка, корректировка. */
    val everything = """
        {
          "format": "planovo", "version": 1, "createdAt": "2026-10-08T18:00:00", "source": "тест",
          "account": {"startDate": "2026-10-05", "startBalance": -16898958, "creditLimit": 18000000},
          "settings": {"horizonMonths": 36, "minimum": 500000, "largeOperation": 2000000},
          "sections": [
            {"id": 1, "name": "Доходы", "kind": "income"},
            {"id": 2, "name": "Кредиты и ипотеки", "kind": "expense", "order": 1},
            {"id": 4, "name": "Повседневные", "kind": "expense", "order": 3}
          ],
          "categories": [
            {"id": 101, "section": 1, "name": "Зарплата Паша"},
            {"id": 102, "section": 2, "name": "Кредит наличными", "icon": "bank", "color": 4280391411},
            {"id": 103, "section": 4, "name": "Еда", "order": 2},
            {"id": 104, "section": 4, "name": "Корм собаке", "parent": 103, "order": 1},
            {"id": 105, "section": 4, "name": "Старая статья", "archived": true}
          ],
          "rules": [
            {"id": 1, "category": 102, "amount": 1336000, "schedule": {"type": "monthly", "day": 31},
             "start": "2026-10-31", "count": 42, "lastAmount": 320887, "weekendShift": "previous", "title": "Кредит", "note": "27,9%"},
            {"id": 2, "category": 101, "amount": 1300000, "schedule": {"type": "weekly", "days": [1, 3, 6]},
             "start": "2026-10-25", "endDate": "2027-12-31", "note": "аванс"},
            {"id": 3, "category": 103, "amount": 50000, "schedule": {"type": "daily"}, "start": "2026-10-06", "weekendShift": "next"},
            {"id": 4, "category": 104, "amount": 1300000, "schedule": {"type": "everyNDays", "n": 45}, "start": "2026-11-24"},
            {"id": 5, "category": 102, "amount": 1600000, "schedule": {"type": "yearly", "month": 2, "day": 29}, "start": "2026-11-25"},
            {"id": 6, "category": 102, "amount": 100, "schedule": {"type": "lastDay"}, "start": "2026-10-31"}
          ],
          "edits": [
            {"rule": 1, "date": "2026-10-31", "newDate": "2026-10-30", "status": "fact"},
            {"rule": 3, "date": "2026-10-07", "newAmount": 43800, "status": "fact", "note": "дешевле"},
            {"rule": 3, "date": "2026-10-08", "status": "skipped"}
          ],
          "operations": [
            {"id": 1, "date": "2026-10-14", "amount": 2500000, "category": 101, "note": "Вернули долг"},
            {"id": 2, "date": "2026-11-01", "amount": 3000000, "category": 103, "plannedAmount": 3000000, "purchase": 7},
            {"id": 3, "date": "2026-10-06", "amount": 120000, "category": 103, "status": "fact"}
          ],
          "purchases": [
            {"id": 7, "title": "Зимняя резина", "amount": 3000000, "category": 103, "priority": 2, "status": "planned", "desiredDate": "2026-11-01"},
            {"id": 8, "title": "Велосипед", "amount": 5000000, "category": 103, "priority": 4, "note": "мечта"}
          ],
          "adjustments": [{"id": 1, "date": "2026-10-20", "actual": -14321000, "calculated": -14000000, "note": "сверка"}],
          "earners": [
            {"id": 1, "name": "Паша", "workdays": [2,3,4,5,6,7], "monthly": {"2026-10": 12000000, "2027-01": 9600000},
             "daily": {"2026-10-01": 277000, "2026-10-02": 506000}},
            {"id": 2, "name": "Аня", "workdays": [1,2,3,4,5], "productionCalendar": true, "monthly": {"2026-10": 13500000}}
          ],
          "calendar": [
            {"date": "2026-11-04", "name": "День народного единства"},
            {"date": "2027-02-20", "name": "Рабочая суббота", "workday": true}
          ]
        }
    """.trimIndent()
}
