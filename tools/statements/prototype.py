# Прототип общего разборщика выписок (этап 16, см. docs/plan.md) — образец для кода в ядре, не часть приложения.
# Один разборщик для всех банков: никаких названий банков и шаблонов, только общие признаки строк.
# Проверен 01.12.2026 на выписках четырёх банков (три PDF и одна Excel): поступления и расходы
# сошлись с итогами в самих документах. Сами выписки в репозиторий не кладём.
#
# Запуск: pip install pdfplumber openpyxl; python3 tools/statements/prototype.py выписка.pdf таблица.xlsx …
# Печатает: сколько строк, какая колонка — сумма операции, сошлись ли итоги, первые две записи.
#
# Как работает:
# - запись — строка, которая начинается с даты ДД.ММ.ГГГГ и содержит сумму; следующие строки без даты — её описание;
# - даты и время из строки убираются, прежде чем искать суммы (числа с копейками, «₽», «RUB»);
# - знак: «−» — расход; если в документе где-то есть «+», сумма без знака — тоже расход;
# - колонка суммы операции — та, при которой поступления и расходы равны итогам документа
#   («Пополнения/Поступления/Зачисления» и «Расходы/Списания/Расходные операции»);
# - таблица: колонка даты — где больше всего дат, сумм — где >80 % строк числа, описание — самая длинная.
import sys, re, openpyxl, pdfplumber
DATE = r'\d\d\.\d\d\.\d{4}'
MONEY = re.compile(r'(?<![\d.,])([+\-−]?)(\d{1,3}(?:[ \u00a0]\d{3})*|\d+)([.,]\d{1,2})(?:\s?(₽|RUB|RUR|руб\.?))?(?![\d.,])')
INC = r'(Пополнени[ея]|Поступлени[ея]|Зачислени[ея])'
EXP = r'(Расходы|Списани[ея]|Расходные операции)'
def num(sign, ip, frac): 
    v = round(float(ip.replace(' ','').replace('\u00a0','') + frac.replace(',', '.')) * 100)
    return v, sign
def money_tokens(s):
    s = re.sub(DATE, ' ', s); s = re.sub(r'\b\d\d:\d\d(:\d\d)?\b', ' ', s); s = re.sub(r'\d\d-\d\d-\d{4}', ' ', s)
    return [num(m.group(1), m.group(2), m.group(3)) for m in MONEY.finditer(s)]
def totals(lines):
    inc = exp = None
    for ln in lines:
        for pat, which in ((INC, 'inc'), (EXP, 'exp')):
            m = re.match(r'^\s*' + pat + r'\s*:?\s*(.*)$', ln)
            if m:
                t = money_tokens(m.group(2))
                if t:
                    if which == 'inc' and inc is None: inc = t[0][0]
                    if which == 'exp' and exp is None: exp = t[0][0]
    return inc, exp
def from_lines(lines):
    recs = []
    for ln in lines:
        if re.match('^' + DATE, ln) and money_tokens(ln):
            recs.append([ln])
        elif recs and not re.fullmatch(DATE, ln.strip()):
            recs[-1].append(ln)
    out = []
    plus_used = any(t[1] == '+' for r in recs for t in money_tokens(r[0]))
    for r in recs:
        toks = money_tokens(r[0])
        out.append(dict(date=r[0][:10], toks=toks, text=' '.join(r)))
    return out, plus_used
def pick(recs, plus_used, k):
    res = []
    for r in recs:
        if len(r['toks']) <= k: return None
        v, s = r['toks'][k]
        res.append(-v if (s in '-−' and s) or (not s and plus_used) else v)
    return res
def parse_pdf(path):
    lines = "\n".join(p.extract_text() or '' for p in pdfplumber.open(path).pages).split("\n")
    recs, plus = from_lines(lines)
    return recs, plus, totals(lines)
def parse_table(path):
    rows = [[('' if c is None else str(c)) for c in r] for r in openpyxl.load_workbook(path, data_only=True).active.iter_rows(values_only=True)]
    lines = [' '.join(c for c in r if c) for r in rows]
    tot = totals(lines)
    ncol = max(len(r) for r in rows)
    datecol = next(c for c in range(ncol) if sum(bool(re.fullmatch(DATE, r[c])) for r in rows if c < len(r)) > 5)
    data = [r for r in rows if re.fullmatch(DATE, r[datecol])]
    numcols = [c for c in range(ncol) if sum(bool(re.fullmatch(r'[+\-−]?[\d\s\u00a0]+([.,]\d+)?', r[c].strip())) for r in data) > len(data) * 0.8 and c != datecol]
    desc = max(range(ncol), key=lambda c: sum(len(r[c]) for r in data))
    recs = [dict(date=r[datecol], toks=[(round(float(r[c].replace(' ','').replace('\u00a0','').replace(',','.').replace('−','-').lstrip('+-')) * 100), '-' if r[c].strip()[0] in '-−' else '+') for c in numcols], text=r[desc]) for r in data]
    return recs, True, tot
for path in sys.argv[1:]:
    recs, plus, (inc, exp) = parse_table(path) if path.endswith('.xlsx') else parse_pdf(path)
    found = None
    for k in range(3):
        vals = pick(recs, plus, k)
        if vals is None: break
        i, e = sum(v for v in vals if v > 0), -sum(v for v in vals if v < 0)
        if (inc is None or i == inc) and (exp is None or e == exp):
            found = (k, i, e); break
    tag = path.split('/')[-1][:8]
    if found:
        print(f'{tag}: строк {len(recs)}, сумма — колонка {found[0]+1}; поступления {found[1]/100:,.2f}, расходы {found[2]/100:,.2f} — сходится с итогом в документе'.replace(',', ' '))
    else:
        print(f'{tag}: строк {len(recs)}, итоги НЕ сошлись (в документе {inc}, {exp})')
    for r in recs[:2]: print('   ', r['date'], r['toks'][found[0] if found else 0], '|', re.sub(r'\s+', ' ', r['text'])[:90])
