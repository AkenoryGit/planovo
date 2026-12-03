#!/bin/bash
# Сервер Planovo: установка и обновление на Ubuntu 24.04 (шаг 10.3 ТЗ «Planovo для двоих»).
#
# Запускает выкладка (.github/workflows/server.yml) от root перед каждой новой версией; повторный запуск
# ничего не ломает. Ставит PostgreSQL, Java, Caddy (HTTPS с бесплатным сертификатом Let's Encrypt),
# службу planovo, ночные зашифрованные копии базы, автообновления системы, брандмауэр и вход по SSH только по ключу.
#
# Секреты — /etc/planovo/secrets.env (кладёт выкладка из секретов GitHub): MAIL_USER и MAIL_PASSWORD (ящик Planovo
# на Mail.ru и пароль для внешнего приложения: коды входа, письма о сбоях, ночные копии), BACKUP_PASSPHRASE,
# ALERT_EMAIL, FCM_SERVICE_ACCOUNT_B64 (ключ Firebase для тихих пушей на Android, base64), APNS_KEY_B64, APNS_KEY_ID
# и APNS_TEAM_ID (ключ .p8 из Apple Developer для пушей на iPhone, base64), APPLE_AUDIENCE; по желанию —
# SMTP_HOST/SMTP_PORT/SMTP_TLS (другой почтовый сервер), BACKUP_EMAIL (куда слать копии), хранилище S3 для копий
# (BACKUP_URL — адрес бакета, BACKUP_REGION, BACKUP_KEY_ID, BACKUP_SECRET), YC_KEY_ID/YC_SECRET (Yandex Cloud Postbox
# вместо ящика). Пароль базы создаётся здесь и хранится только на сервере (/etc/planovo/db-password).
#
# PLANOVO_TEST=1 — проверка в CI на чистой Ubuntu: адрес localhost, свой сертификат Caddy, без брандмауэра и SSH.
set -euo pipefail
DOMAIN=${PLANOVO_DOMAIN:-planovo-app.ru}
TEST=${PLANOVO_TEST:-0}
HERE=$(cd "$(dirname "$0")" && pwd)
export DEBIAN_FRONTEND=noninteractive
cd /tmp

step() { echo "== $*"; }

step "Пакеты"
apt-get update -qq
apt-get install -y -qq --no-install-recommends \
  postgresql openjdk-21-jre-headless caddy unattended-upgrades gnupg curl ufw python3 openssl >/dev/null

step "Пользователь и папки"
id -u planovo >/dev/null 2>&1 || useradd --system --home-dir /opt/planovo --shell /usr/sbin/nologin planovo
install -d -m 755 /opt/planovo /opt/planovo/releases
install -d -m 750 -o root -g planovo /etc/planovo
install -d -m 700 /var/backups/planovo
SECRETS=/etc/planovo/secrets.env
[ -f "$SECRETS" ] || install -m 600 /dev/null "$SECRETS"
chmod 600 "$SECRETS"
set -a
# shellcheck disable=SC1090
. "$SECRETS"
set +a

step "База PostgreSQL"
systemctl enable --now postgresql >/dev/null 2>&1
for _ in $(seq 1 30); do runuser -u postgres -- pg_isready -q && break; sleep 1; done
PASS_FILE=/etc/planovo/db-password
if [ ! -s "$PASS_FILE" ]; then (umask 077; openssl rand -hex 24 > "$PASS_FILE"); fi
DB_PASSWORD=$(cat "$PASS_FILE")
runuser -u postgres -- psql -qtA -v ON_ERROR_STOP=1 -v pass="$DB_PASSWORD" >/dev/null <<'SQL'
SELECT 'CREATE ROLE planovo LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'planovo') \gexec
ALTER ROLE planovo PASSWORD :'pass';
SELECT 'CREATE DATABASE planovo OWNER planovo' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'planovo') \gexec
SQL

step "Ключ Firebase (тихие пуши)"
# JSON-ключ сервисного аккаунта — файлом, который читает только служба. Нет ключа или он негодный — сервер
# работает без пушей (телефоны узнают о новом при открытии), выкладка не останавливается.
FCM_FILE=/etc/planovo/fcm.json
FCM_PATH=""
if [ -n "${FCM_SERVICE_ACCOUNT_B64:-}" ]; then
  if printf '%s' "$FCM_SERVICE_ACCOUNT_B64" | base64 -d > "$FCM_FILE.new" 2>/dev/null \
    && python3 -c 'import json, sys
k = json.load(open(sys.argv[1]))
assert k.get("type") == "service_account" and all(k.get(f) for f in ("project_id", "private_key", "client_email"))' "$FCM_FILE.new"; then
    install -m 640 -o root -g planovo "$FCM_FILE.new" "$FCM_FILE"
    FCM_PATH=$FCM_FILE
  else
    echo "ВНИМАНИЕ: FCM_SERVICE_ACCOUNT — не ключ сервисного аккаунта Firebase; сервер будет без пушей" >&2
  fi
  rm -f "$FCM_FILE.new"
fi
[ -n "$FCM_PATH" ] || rm -f "$FCM_FILE"

step "Ключ APNs (тихие пуши на iPhone)"
# Ключ .p8 из Apple Developer (шаг 12.4) — файлом, который читает только служба, плюс его номер и номер команды.
# Нет ключа или он негодный — сервер работает без пушей на iPhone (iPhone узнаёт о новом при открытии).
APNS_FILE=/etc/planovo/apns.p8
APNS_PATH=""
APNS_KEY_ID=$(printf '%s' "${APNS_KEY_ID:-}" | tr -d '[:space:]')
APNS_TEAM_ID=$(printf '%s' "${APNS_TEAM_ID:-}" | tr -d '[:space:]')
if [ -n "${APNS_KEY_B64:-}" ]; then
  if [ -n "$APNS_KEY_ID" ] && [ -n "$APNS_TEAM_ID" ] \
    && printf '%s' "$APNS_KEY_B64" | base64 -d > "$APNS_FILE.new" 2>/dev/null \
    && grep -q -- '-----BEGIN PRIVATE KEY-----' "$APNS_FILE.new"; then
    install -m 640 -o root -g planovo "$APNS_FILE.new" "$APNS_FILE"
    APNS_PATH=$APNS_FILE
  else
    echo "ВНИМАНИЕ: APNS_KEY — не ключ .p8 из Apple Developer (или нет APNS_KEY_ID, APNS_TEAM_ID); сервер будет без пушей на iPhone" >&2
  fi
  rm -f "$APNS_FILE.new"
fi
[ -n "$APNS_PATH" ] || rm -f "$APNS_FILE"

step "Почта"
# Ящик Planovo: по умолчанию Mail.ru (smtp.mail.ru:465, TLS). Отправитель — сам ящик: чужой адрес Mail.ru не примет.
# Пробелы и переводы строки при вставке в GitHub — мимо (в адресе и пароле приложения их не бывает).
MAIL_USER=$(printf '%s' "${MAIL_USER:-}" | tr -d '[:space:]')
MAIL_PASSWORD=$(printf '%s' "${MAIL_PASSWORD:-}" | tr -d '[:space:]')
if [ -n "$MAIL_USER" ]; then
  SMTP_HOST=${SMTP_HOST:-smtp.mail.ru}
  MAIL_FROM="Planovo <$MAIL_USER>"
else
  SMTP_HOST=""
  MAIL_FROM="Planovo <no-reply@$DOMAIN>"
  echo "ВНИМАНИЕ: нет ящика (MAIL_USER) — вход по почте не работает, письма о сбоях и копии почтой не уходят" >&2
fi
# Копии в Yandex Object Storage по-старому (BACKUP_BUCKET и ключ Yandex Cloud), если адрес хранилища не задан.
if [ -z "${BACKUP_URL:-}" ] && [ -n "${BACKUP_BUCKET:-}" ] && [ -n "${YC_KEY_ID:-}" ]; then
  BACKUP_URL="https://storage.yandexcloud.net/$BACKUP_BUCKET"
  BACKUP_REGION=ru-central1
  BACKUP_KEY_ID=$YC_KEY_ID
  BACKUP_SECRET=${YC_SECRET:-}
fi

step "Настройки сервера"
# Отчёты о сбоях (этап 14.5): SHA-256 служебного ключа для GET /admin/crashes. Сам ключ — файлом в закрытом архиве
# (workflow «Сбои» в planovo-archive), здесь — только отпечаток: по нему ключ не восстановить.
ADMIN_KEY_SHA256=${ADMIN_KEY_SHA256:-ef3f3e35eab5abd0bde814b04881c2578cdf84465213983f507720cf0cb1205a}
# Строка для EnvironmentFile systemd: значение в кавычках, без кавычек, обратной косой черты и переводов строки внутри.
env_line() {
  if [[ "$2" == *[\"\\]* || "$2" == *$'\n'* ]]; then echo "Недопустимый символ в $1" >&2; exit 1; fi
  printf '%s="%s"\n' "$1" "$2"
}
{
  env_line PLANOVO_DB_URL "jdbc:postgresql://127.0.0.1:5432/planovo"
  env_line PLANOVO_DB_USER planovo
  env_line PLANOVO_DB_PASSWORD "$DB_PASSWORD"
  env_line PLANOVO_HOST 127.0.0.1
  env_line PLANOVO_PORT 8080
  env_line PLANOVO_PUBLIC_URL "https://$DOMAIN"
  env_line PLANOVO_TRUST_PROXY true
  env_line PLANOVO_MAIL_FROM "$MAIL_FROM"
  env_line PLANOVO_SMTP_HOST "$SMTP_HOST"
  env_line PLANOVO_SMTP_PORT "${SMTP_PORT:-}"
  env_line PLANOVO_SMTP_TLS "${SMTP_TLS:-}"
  env_line PLANOVO_SMTP_USER "$MAIL_USER"
  env_line PLANOVO_SMTP_PASSWORD "$MAIL_PASSWORD"
  env_line PLANOVO_POSTBOX_KEY_ID "${YC_KEY_ID:-}"
  env_line PLANOVO_POSTBOX_SECRET "${YC_SECRET:-}"
  env_line PLANOVO_APPLE_AUDIENCE "${APPLE_AUDIENCE:-}"
  env_line PLANOVO_FCM_CREDENTIALS "$FCM_PATH"
  env_line PLANOVO_APNS_KEY "$APNS_PATH"
  env_line PLANOVO_APNS_KEY_ID "$([ -n "$APNS_PATH" ] && echo "$APNS_KEY_ID")"
  env_line PLANOVO_APNS_TEAM_ID "$([ -n "$APNS_PATH" ] && echo "$APNS_TEAM_ID")"
  env_line PLANOVO_MIN_ANDROID "${MIN_ANDROID:-0.10.0}"
  env_line PLANOVO_MIN_IOS "${MIN_IOS:-0.1.0}"
  env_line PLANOVO_ADMIN_KEY_SHA256 "$ADMIN_KEY_SHA256"
} > /etc/planovo/env.new
install -m 640 -o root -g planovo /etc/planovo/env.new /etc/planovo/env
rm -f /etc/planovo/env.new
# Для копий и писем о сбоях — только root.
{
  env_line MAIL_USER "$MAIL_USER"
  env_line MAIL_PASSWORD "$MAIL_PASSWORD"
  env_line MAIL_FROM "$MAIL_FROM"
  env_line SMTP_HOST "$SMTP_HOST"
  env_line SMTP_PORT "${SMTP_PORT:-}"
  env_line SMTP_TLS "${SMTP_TLS:-}"
  env_line ALERT_EMAIL "${ALERT_EMAIL:-}"
  env_line BACKUP_PASSPHRASE "${BACKUP_PASSPHRASE:-}"
  env_line BACKUP_EMAIL "${BACKUP_EMAIL:-}"
  env_line BACKUP_URL "${BACKUP_URL:-}"
  env_line BACKUP_REGION "${BACKUP_REGION:-}"
  env_line BACKUP_KEY_ID "${BACKUP_KEY_ID:-}"
  env_line BACKUP_SECRET "${BACKUP_SECRET:-}"
} > /etc/planovo/ops.env.new
install -m 600 /etc/planovo/ops.env.new /etc/planovo/ops.env
rm -f /etc/planovo/ops.env.new

step "Скрипты и службы"
install -m 755 "$HERE"/bin/planovo-* /usr/local/bin/
install -m 644 "$HERE"/systemd/* /etc/systemd/system/
systemctl daemon-reload
systemctl enable planovo.service >/dev/null 2>&1
systemctl enable --now planovo-backup.timer planovo-restore-check.timer >/dev/null 2>&1

step "HTTPS (Caddy)"
if [ "$TEST" = 1 ]; then
  SITE=localhost
  TLS="tls internal"
else
  SITE=$DOMAIN
  TLS=""
fi
{
  echo "$SITE {"
  [ -n "$TLS" ] && echo "	$TLS"
  cat <<'EOF'
	encode gzip
	reverse_proxy 127.0.0.1:8080 {
		header_up X-Real-IP {remote_host}
	}
}
EOF
  if [ "$TEST" != 1 ]; then
    echo "www.$DOMAIN {"
    echo "	redir https://$DOMAIN{uri} permanent"
    echo "}"
  fi
  # Сайты других приложений на этом сервере (сервер «Персоналки» — /etc/caddy/sites/trener.caddy) — своими файлами:
  # Caddyfile пишется здесь целиком заново, без этой строки каждая выкладка Planovo выключала бы их.
  echo "import /etc/caddy/sites/*.caddy"
} > /etc/caddy/Caddyfile.new
caddy validate --config /etc/caddy/Caddyfile.new --adapter caddyfile >/dev/null 2>&1 || {
  caddy validate --config /etc/caddy/Caddyfile.new --adapter caddyfile
  exit 1
}
mv /etc/caddy/Caddyfile.new /etc/caddy/Caddyfile
systemctl enable caddy >/dev/null 2>&1
systemctl reload caddy 2>/dev/null || systemctl restart caddy

step "Автообновления системы"
cat > /etc/apt/apt.conf.d/20auto-upgrades <<'EOF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
EOF
# Обновление, которому нужна перезагрузка (ядро), — ночью: 23:30 UTC = 02:30 по Москве.
cat > /etc/apt/apt.conf.d/52planovo-upgrades <<'EOF'
Unattended-Upgrade::Automatic-Reboot "true";
Unattended-Upgrade::Automatic-Reboot-Time "23:30";
EOF

if [ "$TEST" != 1 ]; then
  step "Подкачка"
  # 2 ГБ памяти хватает, но запас на случай всплеска не помешает.
  if ! swapon --show | grep -q .; then
    fallocate -l 1G /swapfile && chmod 600 /swapfile && mkswap /swapfile >/dev/null && swapon /swapfile
    grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
  fi

  step "Брандмауэр: только SSH, HTTP и HTTPS"
  ufw allow OpenSSH >/dev/null
  ufw allow 80/tcp >/dev/null
  ufw allow 443/tcp >/dev/null
  ufw allow 443/udp >/dev/null
  ufw --force enable >/dev/null

  step "SSH — только по ключу"
  if [ -s /root/.ssh/authorized_keys ]; then
    cat > /etc/ssh/sshd_config.d/10-planovo.conf <<'EOF'
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin prohibit-password
EOF
    sshd -t
    systemctl try-reload-or-restart ssh 2>/dev/null || true
  fi
fi

step "Готово"
# Итог — одной строкой (выкладка показывает её в итогах сборки): что настроено, без адресов и ключей.
SYSTEM=$(. /etc/os-release && echo "$PRETTY_NAME")
MAIL_STATE=$([ -n "$MAIL_USER" ] && [ -n "$MAIL_PASSWORD" ] && echo "ящик $SMTP_HOST" || echo "НЕ настроена")
PUSH_STATE="Android $([ -n "$FCM_PATH" ] && echo "есть" || echo "НЕТ ключа Firebase"), iPhone $([ -n "$APNS_PATH" ] && echo "есть" || echo "НЕТ ключа APNs")"
COPY_STATE=$([ -n "${BACKUP_PASSPHRASE:-}" ] && echo "пароль есть" || echo "НЕТ пароля копий")
[ -n "$MAIL_USER" ] && COPY_STATE="$COPY_STATE, письмом в ящик"
[ -n "${BACKUP_URL:-}" ] && COPY_STATE="$COPY_STATE, в S3"
echo "ИТОГ: $SYSTEM; почта — $MAIL_STATE; пуши — $PUSH_STATE; копии — $COPY_STATE; письма о сбоях — $([ -n "${ALERT_EMAIL:-}" ] && echo есть || echo 'НЕТ ALERT_EMAIL')"
