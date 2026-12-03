#!/usr/bin/env python3
"""
Независимая проверка файла импорта: считает остатки по дням так же, как ядро Planovo
(ТЗ 4.4), и сравнивает с эталоном Excel (*.expected.json).
Источник истины — тест ядра на Kotlin; этот скрипт нужен, чтобы быстро проверить
конвертер, не дожидаясь сборки.

  python3 tools/check_planovo.py import.planovo.json import.expected.json

С --write ДО (дата) — не сравнивает, а пишет эталон сам: остатки с даты старта по ДО и итоги месяцев.
Так сделан эталон демо-семьи (core/src/jvmTest/resources/golden/demo.*): на таблице Excel этот расчёт
совпал с Excel день в день, а тест ядра сверяет с ним свой расчёт.

  python3 tools/check_planovo.py demo.planovo.json demo.expected.json --write 2027-12-31
"""
import datetime as dt
import json
import sys
from collections import defaultdict


def month_len(y, m):
    return (dt.date(y + (m == 12), m % 12 + 1, 1) - dt.timedelta(days=1)).day


def nominal(schedule, start):
    t = schedule["type"]
    d = start
    if t in ("monthly", "lastDay"):
        y, m = start.year, start.month
        while True:
            day = month_len(y, m) if t == "lastDay" else min(schedule["day"], month_len(y, m))
            x = dt.date(y, m, day)
            if x >= start:
                yield x
            y, m = (y + 1, 1) if m == 12 else (y, m + 1)
    elif t == "weekly":
        days = set(schedule["days"])
        while True:
            if d.isoweekday() in days:
                yield d
            d += dt.timedelta(days=1)
    elif t == "daily":
        while True:
            yield d
            d += dt.timedelta(days=1)
    elif t == "everyNDays":
        while True:
            yield d
            d += dt.timedelta(days=schedule["n"])
    elif t == "yearly":
        y = start.year
        while True:
            x = dt.date(y, schedule["month"], min(schedule["day"], month_len(y, schedule["month"])))
            if x >= start:
                yield x
            y += 1
    else:
        raise ValueError(t)


def main(import_path, expected_path, write_until=None):
    data = json.load(open(import_path, encoding="utf-8"))
    if write_until:
        until = dt.date.fromisoformat(write_until)
    else:
        exp = json.load(open(expected_path, encoding="utf-8"))
        until = max(dt.date.fromisoformat(d) for d in exp["days"])
    kind = {s["id"]: s["kind"] for s in data["sections"]}
    cat_kind = {c["id"]: kind[c["section"]] for c in data["categories"]}
    edits = {(e["rule"], e["date"]): e for e in data["edits"]}
    used_edits = set()
    inc, exp_ = defaultdict(int), defaultdict(int)

    def add(date, amount, cat, status):
        if status == "skipped":
            return
        (inc if cat_kind[cat] == "income" else exp_)[date] += amount

    for r in data["rules"]:
        start = dt.date.fromisoformat(r["start"])
        end = dt.date.fromisoformat(r["endDate"]) if "endDate" in r else None
        count = r.get("count")
        gen = nominal(r["schedule"], start)
        cur = next(gen)
        i = 0

        def within(x, idx):
            return (end is None or x <= end) and (count is None or idx < count)

        if not within(cur, 0):
            continue
        while cur <= until + dt.timedelta(days=400):
            nxt = next(gen)
            last = not within(nxt, i + 1)
            amount = r["lastAmount"] if last and "lastAmount" in r else r["amount"]
            e = edits.get((r["id"], cur.isoformat()))
            date, status = cur, "plan"
            if e:
                used_edits.add((r["id"], cur.isoformat()))
                date = dt.date.fromisoformat(e.get("newDate", cur.isoformat()))
                amount = e.get("newAmount", amount)
                status = e.get("status", "plan")
            add(date, amount, r["category"], status)
            if last:
                break
            cur, i = nxt, i + 1
    for op in data["operations"]:
        add(dt.date.fromisoformat(op["date"]), op["amount"], op["category"], op.get("status", "plan"))
    unused = set(edits) - used_edits
    if unused:
        print(f"ОШИБКА: исключения без вхождения: {sorted(unused)[:5]}")

    start = dt.date.fromisoformat(data["account"]["startDate"])
    bal = {start: data["account"]["startBalance"]}
    d = start
    while d < until:
        d += dt.timedelta(days=1)
        bal[d] = bal[d - dt.timedelta(days=1)] + inc[d] - exp_[d]

    if write_until:
        months = []
        y, mo = start.year, start.month
        while (y, mo) <= (until.year, until.month):
            days = [dt.date(y, mo, k) for k in range(1, month_len(y, mo) + 1)]
            known = [x for x in days if x in bal]  # месяц старта — остатки с даты старта, итоги — за весь месяц
            months.append({"month": f"{y}-{mo:02d}", "income": sum(inc[x] for x in days),
                           "expense": sum(exp_[x] for x in days), "endBalance": bal[known[-1]],
                           "minBalance": min(bal[x] for x in known)})
            y, mo = (y + 1, 1) if mo == 12 else (y, mo + 1)
        out = {"source": data.get("source", ""), "startDate": start.isoformat(),
               "days": {k.isoformat(): v for k, v in sorted(bal.items())}, "months": months}
        with open(expected_path, "w", encoding="utf-8") as f:
            json.dump(out, f, ensure_ascii=False, indent=1)
            f.write("\n")
        print(f"Эталон: {len(bal)} дней, {len(months)} месяцев → {expected_path}")
        return 1 if unused else 0

    bad = [(k, v, bal.get(dt.date.fromisoformat(k))) for k, v in exp["days"].items()
           if bal.get(dt.date.fromisoformat(k)) != v]
    print(f"Дни: совпало {len(exp['days']) - len(bad)} из {len(exp['days'])}")
    for k, v, mine in bad[:10]:
        print(f"  {k}: Excel {v / 100:,.2f}, расчёт {mine / 100 if mine is not None else None:,.2f}")
    bad_m = 0
    for m in exp["months"]:
        y, mo = map(int, m["month"].split("-"))
        days = [dt.date(y, mo, k) for k in range(1, month_len(y, mo) + 1)]
        income = sum(inc[x] for x in days)
        expense = sum(exp_[x] for x in days)
        endb = bal.get(days[-1])
        minb = min(bal[x] for x in days if x in bal)
        ok = (income, expense, endb, minb) == (m["income"], m["expense"], m["endBalance"], m["minBalance"])
        if not ok:
            bad_m += 1
            print(f"  {m['month']}: Excel {m}, расчёт {(income, expense, endb, minb)}")
    print(f"Месяцы: совпало {len(exp['months']) - bad_m} из {len(exp['months'])}")
    return 1 if bad or bad_m or unused else 0


if __name__ == "__main__":
    args = sys.argv[1:]
    write = None
    if "--write" in args:
        i = args.index("--write")
        write = args[i + 1]
        del args[i:i + 2]
    sys.exit(main(args[0], args[1], write))
