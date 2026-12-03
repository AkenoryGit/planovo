"""Поддельное хранилище S3 для проверки установки сервера в CI: PUT /<бакет>/<файл> — сохраняет файл в папку OUT.

Требует подпись AWS SigV4 с ключом KEY_ID и регионом REGION (проверяет вид заголовка, не саму подпись — её
проверяет MailTest). Запуск: python3 fake-cloud.py <порт> <папка> <key id> <регион>
"""
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT, OUT, KEY_ID, REGION = int(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4]
os.makedirs(OUT, exist_ok=True)


class Handler(BaseHTTPRequestHandler):
    def do_PUT(self):
        auth = self.headers.get("Authorization", "")
        if not (auth.startswith(f"AWS4-HMAC-SHA256 Credential={KEY_ID}/") and f"/{REGION}/s3/aws4_request" in auth):
            self.send_response(403)
            self.end_headers()
            return
        name = self.path.strip("/").replace("/", "__")
        with open(os.path.join(OUT, name), "wb") as f:
            f.write(self.rfile.read(int(self.headers.get("Content-Length", "0"))))
        self.send_response(200)
        self.end_headers()

    def log_message(self, *args):
        pass


ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
