"""Поддельный почтовый сервер (SMTP) для проверок: принимает письма и складывает их в папку как mail-N.eml.

Запуск: python3 fake-smtp.py <порт> <папка> <логин> <пароль> [ssl|starttls <сертификат.pem> <ключ.pem>]
Без TLS — как в CI (сервер Planovo и скрипты ходят на 127.0.0.1 с PLANOVO_SMTP_TLS=none). Вход — AUTH PLAIN
или LOGIN с заданными логином и паролем; отправитель письма должен совпадать с логином (как у Mail.ru).
"""
import base64
import os
import socketserver
import ssl
import sys

PORT, OUT, USER, PASSWORD = int(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4]
MODE = sys.argv[5] if len(sys.argv) > 5 else "none"
CONTEXT = None
if MODE in ("ssl", "starttls"):
    CONTEXT = ssl.create_default_context(ssl.Purpose.CLIENT_AUTH)
    CONTEXT.load_cert_chain(sys.argv[6], sys.argv[7])
os.makedirs(OUT, exist_ok=True)


class Session(socketserver.StreamRequestHandler):
    def setup(self):
        if MODE == "ssl":
            self.request = CONTEXT.wrap_socket(self.request, server_side=True)
        super().setup()

    def say(self, line):
        self.wfile.write((line + "\r\n").encode())
        self.wfile.flush()

    def read(self):
        line = self.rfile.readline()
        if not line:
            raise EOFError
        return line.decode("utf-8").rstrip("\r\n")

    def handle(self):
        try:
            self.session()
        except (EOFError, ConnectionError, ssl.SSLError):
            pass

    def session(self):
        self.say("220 fake ESMTP")
        authed = False
        tls = MODE == "ssl"
        sender = None
        recipients = []
        while True:
            line = self.read()
            verb = line.split(" ", 1)[0].upper()
            if verb == "EHLO":
                lines = ["fake"]
                if MODE == "starttls" and not tls:
                    lines.append("STARTTLS")
                else:
                    lines.append("AUTH PLAIN LOGIN")
                for i, l in enumerate(lines):
                    self.say(("250 " if i == len(lines) - 1 else "250-") + l)
            elif verb == "STARTTLS" and MODE == "starttls" and not tls:
                self.say("220 go ahead")
                self.request = CONTEXT.wrap_socket(self.request, server_side=True)
                self.rfile = self.request.makefile("rb")
                self.wfile = self.request.makefile("wb")
                tls = True
            elif verb == "AUTH":
                parts = line.split(" ")
                if MODE == "starttls" and not tls:
                    self.say("530 STARTTLS first")
                    continue
                if parts[1].upper() == "PLAIN":
                    _, user, password = base64.b64decode(parts[2]).decode().split("\0")
                else:
                    self.say("334 VXNlcm5hbWU6")
                    user = base64.b64decode(self.read()).decode()
                    self.say("334 UGFzc3dvcmQ6")
                    password = base64.b64decode(self.read()).decode()
                if user == USER and password == PASSWORD:
                    authed = True
                    self.say("235 ok")
                else:
                    self.say("535 Authentication failed")
            elif verb == "MAIL":
                sender = line[line.index("<") + 1:line.index(">")]
                if not authed:
                    self.say("530 auth first")
                elif sender != USER:
                    self.say("553 sender not owned by auth user")
                else:
                    self.say("250 ok")
            elif verb == "RCPT":
                recipients.append(line[line.index("<") + 1:line.index(">")])
                self.say("250 ok")
            elif verb == "DATA":
                self.say("354 go")
                lines = []
                while True:
                    l = self.read()
                    if l == ".":
                        break
                    lines.append(l[1:] if l.startswith("..") else l)
                n = len([x for x in os.listdir(OUT) if x.startswith("mail-")])
                with open(os.path.join(OUT, f"mail-{n}.eml"), "w", encoding="utf-8") as f:
                    f.write(f"X-Envelope-From: {sender}\r\nX-Envelope-To: {','.join(recipients)}\r\n")
                    f.write("\r\n".join(lines) + "\r\n")
                recipients = []
                self.say("250 queued")
            elif verb == "QUIT":
                self.say("221 bye")
                return
            else:
                self.say("250 ok")


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True

    def handle_error(self, request, client_address):
        pass  # чужой сертификат, оборванное соединение — проверки это и ждут


Server(("127.0.0.1", PORT), Session).serve_forever()
