"""Проверка письма, которое принял поддельный почтовый сервер (fake-smtp.py): есть письмо к адресу с темой по образцу.

Запуск: python3 check-mail.py <папка> <кому> <образец темы (regex)> [файл — вложение должно совпасть с ним байт в байт]
Печатает тему и первую строку текста; не нашлось — код выхода 1.
"""
import email
import email.policy
import glob
import re
import sys

folder, to, pattern = sys.argv[1:4]
attach = sys.argv[4] if len(sys.argv) > 4 else None
found = []
for path in sorted(glob.glob(folder + "/mail-*.eml"), key=lambda p: int(p.rsplit("-", 1)[1].split(".")[0])):
    m = email.message_from_bytes(open(path, "rb").read(), policy=email.policy.default)
    if m["X-Envelope-To"] == to and re.search(pattern, str(m["Subject"])):
        found.append(m)
if not found:
    print(f"нет письма к {to} с темой «{pattern}»", file=sys.stderr)
    sys.exit(1)
m = found[-1]
text = m.get_body(("plain",)).get_content()
print(f"{m['Subject']} | {m['From']} | {text.strip().splitlines()[0]}")
if attach:
    parts = list(m.iter_attachments())
    want = open(attach, "rb").read()
    if len(parts) != 1 or parts[0].get_content() != want:
        print(f"вложение не совпадает с {attach}", file=sys.stderr)
        sys.exit(1)
    print(f"вложение {parts[0].get_filename()}: {len(want)} байт, совпадает")
