#!/usr/bin/env python3
"""
Перенос таблицы «Финансы по дням» (Excel) в файл импорта Planovo (JSON).

Что делает (ТЗ, раздел 9 «Перенос из Excel»):
  * разделы и строки таблицы → разделы и категории;
  * повторяющиеся суммы → регулярные правила (число месяца, дни недели, каждый день,
    каждые N дней, раз в год); отличия отдельных дней → исключения вхождений;
  * всё остальное → разовые операции;
  * остаток на дату старта (лист «Год») → сумма на старте; лимиты кредиток → лимит;
  * комментарии к ячейкам → заметки;
  * строки «Заработал(а) …» → заработок по месяцам и факты по дням.
Дни раньше даты «--as-of» отмечаются фактом, остальные — планом.

Рядом пишется файл эталона (*.expected.json) — значения, которые посчитал сам Excel:
остаток на каждый день и итоги месяцев. По нему тест ядра проверяет расчёт до рубля.

Запуск:
  python3 tools/excel_to_planovo.py "Финансы_по_дням.xlsx" -o import.planovo.json --as-of 2026-10-08
Нужен openpyxl (pip install openpyxl).
"""
import argparse
import datetime as dt
import json
import re
import sys
from collections import Counter, defaultdict
from decimal import Decimal, ROUND_HALF_UP

import openpyxl

WEEKDAYS_RU = ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"]

# Сколько вхождений подряд нужно, чтобы считать суммы регулярными.
MIN_RUN = {"monthly": 3, "lastDay": 3, "daily": 14, "everyNDays": 4, "yearly": 2}
# Порядок предпочтения при равном числе вхождений.
TYPE_ORDER = {"monthly": 0, "lastDay": 1, "weekly": 2, "daily": 3, "everyNDays": 4, "yearly": 5}


def kop(value) -> int:
    """Рубли (число из Excel) → целые копейки, округление половины от нуля."""
    d = Decimal(repr(float(value))) * 100
    return int(d.quantize(Decimal(1), rounding=ROUND_HALF_UP))


def month_len(y, m):
    return (dt.date(y + (m == 12), m % 12 + 1, 1) - dt.timedelta(days=1)).day


def months_between(d0: dt.date, d1: dt.date):
    y, m = d0.year, d0.month
    while (y, m) <= (d1.year, d1.month):
        yield y, m
        y, m = (y + 1, 1) if m == 12 else (y, m + 1)


ARITH = re.compile(r"^=\s*[-+]?[\d\s.,]+(\s*[-+*/]\s*[\d\s.,]+)*\s*$")


def cell_amount(value, cached):
    """Значение ячейки с суммой: число, формула вида =350+120 или закэшированный результат."""
    if value is None or value == "":
        return None
    if isinstance(value, (int, float)):
        return value
    if isinstance(value, str) and value.startswith("="):
        if ARITH.match(value):
            return eval(value[1:].replace(",", ".").replace(" ", ""), {"__builtins__": {}})  # только цифры и + - * /
        return cached if isinstance(cached, (int, float)) else None
    return None


def comment_text(comment):
    """Текст комментария; для «цепочек» нового Excel — сами сообщения без служебной шапки."""
    if comment is None:
        return None
    text = comment.text or ""
    if text.startswith("[Threaded comment]"):
        parts = re.split(r"\n(?:Comment|Reply):\s*\n", text)
        msgs = [p.strip() for p in parts[1:] if p.strip()]
        text = " / ".join(msgs)
    text = re.sub(r"\s+", " ", text).strip()
    return text or None


def section_name(raw: str) -> str:
    name = re.sub(r"\(.*?\)", "", raw).strip()
    return name[:1].upper() + name[1:].lower()


# ——— Чтение книги ———

def is_section_header(label, b_value):
    """
    Заголовок раздела суммирует строки под собой по столбцу B: «=SUM(B14:B25)».
    Строка статьи суммирует свои дни: «=SUM(C14:AG14)». Если формулы нет — заголовок пишется
    заглавными буквами (пояснение в скобках не в счёт): «КРЕДИТЫ И ИПОТЕКИ (всё 10-го)».
    """
    if isinstance(b_value, str) and b_value.startswith("="):
        return re.match(r"^=SUM\(B\d+:B\d+\)$", b_value.replace(" ", ""), re.I) is not None
    letters = [ch for ch in re.sub(r"\(.*?\)", "", label) if ch.isalpha()]
    return len(letters) > 4 and all(ch.isupper() for ch in letters)


class Sheet:
    def __init__(self, ws, ws_cached):
        self.title = ws.title
        self.dates = {}  # колонка → дата
        for c in range(3, ws.max_column + 1):
            v = ws.cell(1, c).value
            if isinstance(v, dt.datetime):
                self.dates[c] = v.date()
        self.sections = []  # [(название, [(строка, имя категории)])]
        self.earn_rows = []  # [(строка, подпись)]
        self.ws, self.wc = ws, ws_cached
        current = None
        for r in range(4, ws.max_row + 1):
            a = ws.cell(r, 1).value
            if not isinstance(a, str) or not a.strip():
                continue
            a = a.strip()
            if a.startswith("ДЛЯ НАГЛЯДНОСТИ"):
                current = "earn"
                continue
            if current == "earn":
                if a.startswith("Заработал"):
                    self.earn_rows.append((r, a))
                continue
            if r >= 8 and is_section_header(a, ws.cell(r, 2).value):
                current = (a, [])
                self.sections.append(current)
            elif isinstance(current, tuple):
                current[1].append((r, a))


def read_book(path):
    wb = openpyxl.load_workbook(path)
    wbc = openpyxl.load_workbook(path, data_only=True)
    names = {n: d.attr_text for n, d in wb.defined_names.items()}

    def named(name, fallback):
        ref = names.get(name, fallback)
        sheet, cell = ref.split("!")
        return wbc[sheet.strip("'")][cell.replace("$", "")].value

    start_date = named("Старт_дата", "Год!$B$3")
    start_balance = named("Старт_остаток", "Год!$B$8")
    limit = named("Лимит", "Год!$B$9")
    if isinstance(start_date, dt.datetime):
        start_date = start_date.date()
    sheets = []
    for ws in wb.worksheets:
        if ws.title == "Год":
            continue
        s = Sheet(ws, wbc[ws.title])
        if s.dates:
            sheets.append(s)
    return wb, wbc, start_date, start_balance, limit, sheets


# ——— Распознавание регулярных сумм ———

def nominal_dates(cand, t0, t1):
    kind = cand[0]
    if kind == "monthly":
        day = cand[1]
        return [dt.date(y, m, min(day, month_len(y, m))) for y, m in months_between(t0, t1)
                if t0 <= dt.date(y, m, min(day, month_len(y, m))) <= t1]
    if kind == "lastDay":
        return [dt.date(y, m, month_len(y, m)) for y, m in months_between(t0, t1)
                if t0 <= dt.date(y, m, month_len(y, m)) <= t1]
    if kind == "weekly":
        days = cand[1]
        out, d = [], t0
        while d <= t1:
            if d.weekday() in days:
                out.append(d)
            d += dt.timedelta(days=1)
        return out
    if kind == "daily":
        return [t0 + dt.timedelta(days=i) for i in range((t1 - t0).days + 1)]
    if kind == "everyNDays":
        n, anchor = cand[1], cand[2]
        d = anchor
        while d - dt.timedelta(days=n) >= t0:
            d -= dt.timedelta(days=n)
        out = []
        while d <= t1:
            out.append(d)
            d += dt.timedelta(days=n)
        return out
    if kind == "yearly":
        m, day = cand[1], cand[2]
        out = []
        for y in range(t0.year, t1.year + 1):
            d = dt.date(y, m, min(day, month_len(y, m)))
            if t0 <= d <= t1:
                out.append(d)
        return out
    raise ValueError(kind)


def min_run(cand):
    if cand[0] == "weekly":
        return max(4, 2 * len(cand[1]))
    return MIN_RUN[cand[0]]


def candidates(rem):
    """Варианты расписаний, которые стоит проверить для оставшихся сумм категории."""
    out = [("monthly", d) for d in range(1, 32)] + [("lastDay",), ("daily",)]
    by_wd = Counter(d.weekday() for d in rem)
    if by_wd:
        top = max(by_wd.values())
        dense = frozenset(w for w, c in by_wd.items() if c >= 0.6 * top and c >= 4)
        if dense and len(dense) < 7:
            out.append(("weekly", dense))
        for w, c in by_wd.items():
            if c >= 4 and frozenset([w]) != dense:
                out.append(("weekly", frozenset([w])))
    by_amount = defaultdict(list)
    for d, v in rem.items():
        by_amount[v].append(d)
    for v, ds in by_amount.items():
        if len(ds) < 3:
            continue
        ds.sort()
        gaps = Counter((b - a).days for a, b in zip(ds, ds[1:]))
        for g, c in gaps.items():
            if c >= 3 and g >= 5 and g % 7 != 0 and not 27 <= g <= 31:
                anchor = next(a for a, b in zip(ds, ds[1:]) if (b - a).days == g)
                out.append(("everyNDays", g, anchor))
    years = defaultdict(set)
    for d in rem:
        years[(d.month, d.day)].add(d.year)
    for (m, day), ys in years.items():
        if len(ys) >= 2:
            out.append(("yearly", m, day))
    return out


def runs(dates, rem):
    """Отрезки подряд идущих вхождений, в каждом из которых есть сумма."""
    out, cur = [], []
    for d in dates:
        if d in rem:
            cur.append(d)
        else:
            if cur:
                out.append(cur)
            cur = []
    if cur:
        out.append(cur)
    return out


def mode_latest(amounts):
    """Самая частая сумма; при равенстве — та, что встречается позже."""
    cnt = Counter(amounts)
    best = max(cnt.values())
    for a in reversed(amounts):
        if cnt[a] == best:
            return a


def trim_edges(run, rem):
    """Для «каждые N дней»: случайное совпадение шага на краю (прививка в день, когда по шагу
    был бы корм) — не вхождение правила."""
    main_amount = mode_latest([rem[d] for d in run])
    while run and rem[run[0]] != main_amount:
        run = run[1:]
    while run and rem[run[-1]] != main_amount:
        run = run[:-1]
    return run


def segment(run, rem, cand):
    """
    Делит отрезок на правила: если в конце сумма надолго сменилась («правка с даты») —
    два правила, иначе одно с самой частой суммой и исключениями.
    Возвращает [(даты, сумма)].
    """
    amounts = [rem[d] for d in run]
    last = amounts[-1]
    j = len(amounts)
    while j > 0 and amounts[j - 1] == last:
        j -= 1
    head, tail = run[:j], run[j:]
    need = min_run(cand)
    if cand[0] != "yearly" and head and len(tail) >= need and len(head) >= need:
        return segment(head, rem, cand) + [(tail, last)]
    return [(run, mode_latest(amounts))]


class Builder:
    def __init__(self, as_of, t0, t1):
        self.as_of, self.t0, self.t1 = as_of, t0, t1
        self.rules, self.edits, self.ops = [], [], []
        self.next_rule, self.next_op = 1, 1
        self.log = []

    def status(self, d):
        return "fact" if d < self.as_of else "plan"

    def category(self, cat_id, name, cells, notes):
        rem = dict(cells)
        while True:
            best = None
            for cand in candidates(rem):
                dates = nominal_dates(cand, self.t0, self.t1)
                for run in runs(dates, rem):
                    if cand[0] == "everyNDays":
                        run = trim_edges(run, rem)
                    if len(run) < min_run(cand):
                        continue
                    key = (len(run), -TYPE_ORDER[cand[0]])
                    if best is None or key > best[0]:
                        best = (key, cand, run, dates)
            if best is None:
                break
            _, cand, run, dates = best
            moved = self.moved_before(cand, run, rem, dates)
            segments = segment(run, rem, cand)
            for i, (seg, amount) in enumerate(segments):
                is_first, is_last = i == 0, i == len(segments) - 1
                open_end = is_last and seg[-1] == dates[-1]
                self.add_rule(cat_id, name, cand, seg, amount, rem, notes,
                              moved if is_first else None, open_end)
            for d in run:
                del rem[d]
            if moved:
                del rem[moved[1]]
        for d in sorted(rem):
            op = {"id": self.next_op, "date": d.isoformat(), "amount": rem[d], "category": cat_id,
                  "status": self.status(d)}
            if d >= self.as_of:
                op["plannedAmount"] = rem[d]
            if notes.get(d):
                op["note"] = notes[d]
            self.ops.append(op)
            self.next_op += 1

    def moved_before(self, cand, run, rem, dates):
        """Платёж месяцем раньше начала отрезка, перенесённый на другой день (только «число месяца»)."""
        if cand[0] not in ("monthly", "lastDay"):
            return None
        i = dates.index(run[0])
        if i == 0:
            return None
        nominal = dates[i - 1]
        near = [d for d in rem if d.year == nominal.year and d.month == nominal.month
                and abs((d - nominal).days) <= 10]
        if not near:
            return None
        actual = min(near, key=lambda d: (abs((d - nominal).days), d))
        return nominal, actual

    def add_rule(self, cat_id, name, cand, seg, amount, rem, notes, moved, open_end):
        rid = self.next_rule
        self.next_rule += 1
        start = moved[0] if moved else seg[0]
        rule = {"id": rid, "category": cat_id, "amount": amount, "schedule": schedule_json(cand),
                "start": start.isoformat()}
        last_amount = None
        if not open_end:
            rule["endDate"] = seg[-1].isoformat()
            if rem[seg[-1]] != amount and len(seg) > 1 and [rem[d] for d in seg].count(rem[seg[-1]]) == 1:
                last_amount = rem[seg[-1]]
                rule["lastAmount"] = last_amount
        # Общий комментарий большинства вхождений — заметка правила.
        seg_notes = [notes.get(d) for d in seg]
        common = Counter(n for n in seg_notes if n)
        rule_note = None
        if common:
            text, c = common.most_common(1)[0]
            if c * 2 >= len(seg):
                rule_note = text
                rule["note"] = text
        self.rules.append(rule)

        def edit(nominal, actual_date, value, note):
            e = {"rule": rid, "date": nominal.isoformat(), "status": self.status(actual_date)}
            if actual_date != nominal:
                e["newDate"] = actual_date.isoformat()
            if value is not None:
                e["newAmount"] = value
            if note:
                e["note"] = note
            if len(e) > 3 or e["status"] != "plan":
                self.edits.append(e)

        if moved:
            nominal, actual = moved
            value = rem[actual]
            edit(nominal, actual, value if value != amount else None,
                 notes.get(actual) if notes.get(actual) != rule_note else None)
        for d in seg:
            planned = last_amount if (last_amount is not None and d == seg[-1]) else amount
            value = rem[d]
            note = notes.get(d)
            edit(d, d, value if value != planned else None, note if note != rule_note else None)
        what = {"monthly": "каждое {}-е", "lastDay": "в последний день месяца", "daily": "каждый день",
                "everyNDays": "каждые {} дней", "yearly": "раз в год {:02d}.{:02d}"}
        if cand[0] == "weekly":
            desc = "по " + ",".join(WEEKDAYS_RU[w] for w in sorted(cand[1]))
        elif cand[0] in ("monthly", "everyNDays"):
            desc = what[cand[0]].format(cand[1])
        elif cand[0] == "yearly":
            desc = what["yearly"].format(cand[2], cand[1])
        else:
            desc = what[cand[0]]
        end = "без конца" if open_end else f"до {seg[-1]:%d.%m.%Y}"
        self.log.append(f"  правило {rid}: «{name}» {amount / 100:,.2f} ₽ {desc}, с {start:%d.%m.%Y} {end}"
                        + (f", последний раз {last_amount / 100:,.2f}" if last_amount is not None else "")
                        + (f", перенос {moved[0]:%d.%m}→{moved[1]:%d.%m}" if moved else ""))


def schedule_json(cand):
    kind = cand[0]
    if kind == "monthly":
        return {"type": "monthly", "day": cand[1]}
    if kind == "lastDay":
        return {"type": "lastDay"}
    if kind == "weekly":
        return {"type": "weekly", "days": sorted(w + 1 for w in cand[1])}
    if kind == "daily":
        return {"type": "daily"}
    if kind == "everyNDays":
        return {"type": "everyNDays", "n": cand[1]}
    if kind == "yearly":
        return {"type": "yearly", "month": cand[1], "day": cand[2]}
    raise ValueError(kind)


# ——— Заработок ———

def earner_from_rows(sheets, label_prefix):
    monthly, daily, workdays = {}, {}, None
    for s in sheets:
        for r, label in s.earn_rows:
            if not label.startswith(label_prefix):
                continue
            first = s.ws.cell(r, 3)
            b = cell_amount(s.ws.cell(r, 2).value, s.wc.cell(r, 2).value)
            month = next(iter(s.dates.values()))
            if b is not None:
                monthly[f"{month.year}-{month.month:02d}"] = kop(b)
            for c, d in s.dates.items():
                v = s.ws.cell(r, c).value
                if isinstance(v, str) and v.startswith("=IF") and workdays is None:
                    m = re.search(r"WEEKDAY\([^)]*,\s*2\)\s*(<>|<|>=|=)\s*(\d)", v)
                    if m:
                        op, n = m.group(1), int(m.group(2))
                        iso = range(1, 8)
                        workdays = [x for x in iso if (x != n if op == "<>" else x < n if op == "<"
                                                       else x >= n if op == ">=" else x == n)]
                elif isinstance(v, (int, float)):
                    daily[d.isoformat()] = kop(v)
    return monthly, daily, workdays or [1, 2, 3, 4, 5]


# ——— Уточнения, которых нет в таблице ———

def apply_hints(hints, builder, categories, t1, warnings):
    """
    ruleEnds: «категория» → {"endDate": "ГГГГ-ММ-ДД"} или {"count": N} — конец бессрочных правил
              (кредиты, у которых в таблице нет последнего платежа).
    yearly:   [{"category": "…", "note": "регулярка"}] — разовые траты, которые повторяются каждый год
              (ДР, страховки): превращаются в правило «раз в год» с этой даты.
    Уточнение не может менять суммы внутри таблицы: такие случаи пропускаются с замечанием.
    """
    names = {c["id"]: c["name"] for c in categories}
    for cat_name, end in hints.get("ruleEnds", {}).items():
        targets = [r for r in builder.rules if names[r["category"]] == cat_name
                   and "endDate" not in r and "count" not in r]
        if not targets:
            warnings.append(f"Уточнение: нет бессрочного правила «{cat_name}»")
            continue
        for r in targets:
            sched = r["schedule"]
            start = dt.date.fromisoformat(r["start"])
            cand = schedule_tuple(sched, start)
            in_table = [d for d in nominal_dates(cand, start, t1)]
            if "count" in end:
                if end["count"] < len(in_table):
                    warnings.append(f"Уточнение «{cat_name}»: {end['count']} раз меньше, чем в таблице ({len(in_table)}) — пропущено")
                    continue
                r["count"] = end["count"]
                last = nominal_dates(cand, start, dt.date(start.year + 60, 12, 31))[end["count"] - 1]
            else:
                last = dt.date.fromisoformat(end["endDate"])
                if in_table and last < in_table[-1]:
                    warnings.append(f"Уточнение «{cat_name}»: конец {last} раньше последнего платежа в таблице — пропущено")
                    continue
                r["endDate"] = last.isoformat()
            builder.log.append(f"  уточнение: «{cat_name}» (правило {r['id']}) — последний платёж {last:%d.%m.%Y}")

    for rule_hint in hints.get("yearly", []):
        cat = rule_hint.get("category")
        pattern = re.compile(rule_hint["note"], re.I) if rule_hint.get("note") else None
        for op in list(builder.ops):
            if cat and names[op["category"]] != cat:
                continue
            if pattern and not pattern.search(op.get("note", "")):
                continue
            d = dt.date.fromisoformat(op["date"])
            nxt = dt.date(d.year + 1, d.month, min(d.day, month_len(d.year + 1, d.month)))
            if nxt <= t1:
                warnings.append(f"Уточнение: «{names[op['category']]}» {d:%d.%m.%Y} — следующий год ещё в таблице, оставлено разовым")
                continue
            rid = builder.next_rule
            builder.next_rule += 1
            rule = {"id": rid, "category": op["category"], "amount": op["amount"],
                    "schedule": {"type": "yearly", "month": d.month, "day": d.day}, "start": d.isoformat()}
            if op.get("note"):
                rule["note"] = op["note"]
            builder.rules.append(rule)
            if op["status"] != "plan":
                builder.edits.append({"rule": rid, "date": d.isoformat(), "status": op["status"]})
            builder.ops.remove(op)
            builder.log.append(f"  уточнение: «{names[op['category']]}» {op['amount'] / 100:,.2f} ₽ раз в год "
                               f"{d:%d.%m}, с {d:%d.%m.%Y} (правило {rid}) — {op.get('note', '')}")


def schedule_tuple(sched, start):
    t = sched["type"]
    if t == "monthly":
        return ("monthly", sched["day"])
    if t == "lastDay":
        return ("lastDay",)
    if t == "weekly":
        return ("weekly", frozenset(x - 1 for x in sched["days"]))
    if t == "daily":
        return ("daily",)
    if t == "everyNDays":
        return ("everyNDays", sched["n"], start)
    if t == "yearly":
        return ("yearly", sched["month"], sched["day"])
    raise ValueError(t)


# ——— Главное ———

def convert(path, as_of, source_name, hints=None):
    wb, wbc, start_date, start_balance, limit, sheets = read_book(path)
    t0 = min(min(s.dates.values()) for s in sheets)
    t1 = max(max(s.dates.values()) for s in sheets)

    # Разделы и категории. Если во всех месяцах одинаковое число строк — строка определяется
    # позицией (переименования не создают новую категорию), иначе — названием.
    sec_names = [section_name(name) for name, _ in sheets[0].sections]
    same_shape = all([len(rows) for _, rows in s.sections] == [len(rows) for _, rows in sheets[0].sections]
                     for s in sheets)
    sections, categories = [], []
    cat_key_to_id, cat_names = {}, defaultdict(list)
    for si, sname in enumerate(sec_names):
        sections.append({"id": si + 1, "name": sname, "kind": "income" if si == 0 else "expense", "order": si})
    for s in sheets:
        for si, (_, rows) in enumerate(s.sections):
            for pos, (_, cname) in enumerate(rows):
                key = (si, pos) if same_shape else (si, cname)
                cat_names[key].append(cname)
    next_cat = 101
    for key in sorted(cat_names, key=lambda k: (k[0], k[1] if same_shape else 0)):
        votes = Counter(cat_names[key])
        top = max(votes.values())
        name = [n for n in reversed(cat_names[key]) if votes[n] == top][0]
        cat_key_to_id[key] = next_cat
        categories.append({"id": next_cat, "section": key[0] + 1, "name": name,
                           "order": len([c for c in categories if c["section"] == key[0] + 1])})
        next_cat += 1

    # Суммы и комментарии по категориям.
    cells = defaultdict(dict)
    notes = defaultdict(dict)
    warnings = []
    for s in sheets:
        for si, (_, rows) in enumerate(s.sections):
            for pos, (r, cname) in enumerate(rows):
                cid = cat_key_to_id[(si, pos) if same_shape else (si, cname)]
                for c, d in s.dates.items():
                    cell = s.ws.cell(r, c)
                    amount = cell_amount(cell.value, s.wc.cell(r, c).value)
                    text = comment_text(cell.comment)
                    if isinstance(cell.value, str) and amount is None:
                        warnings.append(f"{s.title}!{cell.coordinate}: не число «{cell.value}» — пропущено")
                    if amount is None or kop(amount) == 0:
                        if text:
                            warnings.append(f"{s.title}!{cell.coordinate} «{cname}»: комментарий без суммы — «{text}»")
                        continue
                    cells[cid][d] = cells[cid].get(d, 0) + kop(amount)
                    if text:
                        notes[cid][d] = text

    builder = Builder(as_of, t0, t1)
    for cat in categories:
        if cells[cat["id"]]:
            builder.category(cat["id"], cat["name"], cells[cat["id"]], notes[cat["id"]])

    if hints:
        apply_hints(hints, builder, categories, t1, warnings)

    earners = []
    for i, (prefix, name) in enumerate([("Заработал Дима", "Дима"), ("Заработала Марина", "Марина")]):
        monthly, daily, workdays = earner_from_rows(sheets, prefix)
        if monthly or daily:
            e = {"id": i + 1, "name": name, "workdays": workdays, "monthly": monthly}
            if workdays == [1, 2, 3, 4, 5]:
                # Пн–Пт в таблице = офисный график: работает по производственному календарю (ответ Дмитрия 08.10.2026).
                e["productionCalendar"] = True
            if daily:
                e["daily"] = daily
            earners.append(e)

    data = {
        "format": "planovo",
        "version": 1,
        "createdAt": dt.datetime.now().replace(microsecond=0).isoformat(),
        "source": source_name,
        "account": {"startDate": start_date.isoformat(), "startBalance": kop(start_balance),
                    "creditLimit": kop(limit or 0)},
        "settings": {"horizonMonths": 24},
        "sections": sections,
        "categories": categories,
        "rules": builder.rules,
        "edits": builder.edits,
        "operations": builder.ops,
        "earners": earners,
    }

    # Эталон: что посчитал сам Excel.
    expected = {"source": source_name, "startDate": start_date.isoformat(), "days": {}, "months": []}
    yws = wbc["Год"]
    for s in sheets:
        for c, d in s.dates.items():
            v = s.wc.cell(3, c).value
            if isinstance(v, (int, float)):
                expected["days"][d.isoformat()] = kop(v)
    month_rows = {}
    for r in range(1, yws.max_row + 1):
        f = wb["Год"].cell(r, 5).value
        m = re.match(r"^='?(.+?)'?!B3$", f) if isinstance(f, str) else None
        if m:
            month_rows[m.group(1)] = r
    for s in sheets:
        r = month_rows.get(s.title)
        if r is None:
            continue
        first = next(iter(s.dates.values()))
        vals = [yws.cell(r, c).value for c in range(2, 7)]
        if not all(isinstance(v, (int, float)) for v in vals):
            warnings.append(f"Год: нет посчитанных итогов для «{s.title}» — откройте и сохраните файл в Excel")
            continue
        expected["months"].append({"month": f"{first.year}-{first.month:02d}", "income": kop(vals[0]),
                                   "expense": kop(vals[1]), "endBalance": kop(vals[3]),
                                   "minBalance": kop(vals[4])})
    return data, expected, builder.log, warnings


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("xlsx")
    ap.add_argument("-o", "--output", required=True, help="файл импорта .planovo.json")
    ap.add_argument("--as-of", help="«сегодня» ГГГГ-ММ-ДД: дни раньше — факт (по умолчанию сегодня)")
    ap.add_argument("--source-name", help="имя исходного файла для заметки в импорте")
    ap.add_argument("--hints", help="уточнения к таблице (JSON): сроки кредитов, ежегодные траты — см. tools/README.md")
    args = ap.parse_args()
    as_of = dt.date.fromisoformat(args.as_of) if args.as_of else dt.date.today()
    hints = json.load(open(args.hints, encoding="utf-8")) if args.hints else None
    data, expected, log, warnings = convert(args.xlsx, as_of, args.source_name or args.xlsx.split("/")[-1], hints)
    with open(args.output, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=1)
        f.write("\n")
    exp_path = re.sub(r"(\.planovo)?\.json$", "", args.output) + ".expected.json"
    with open(exp_path, "w", encoding="utf-8") as f:
        json.dump(expected, f, ensure_ascii=False, indent=1)
        f.write("\n")
    print(f"Готово: {args.output}")
    print(f"  разделов {len(data['sections'])}, категорий {len(data['categories'])}, правил {len(data['rules'])}, "
          f"исключений {len(data['edits'])}, разовых {len(data['operations'])}")
    print(f"Эталон Excel: {exp_path} — дней {len(expected['days'])}, месяцев {len(expected['months'])}")
    print("Регулярные:")
    print("\n".join(log))
    if warnings:
        print("Замечания:")
        for w in warnings:
            print("  " + w)


if __name__ == "__main__":
    sys.exit(main())
