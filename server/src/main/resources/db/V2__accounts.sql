-- Сервер Planovo, схема 2 (шаг 10.2): вход по коду и через Apple, приглашения, выход и удаление аккаунта.

-- Удаление аккаунта — с отсрочкой 30 дней: до этого вход тем же способом его восстанавливает
-- (и возвращает в семью, если она ещё есть). Потом человек удаляется совсем, в истории — «удалённый участник».
ALTER TABLE users ADD COLUMN deleted_at timestamptz;
ALTER TABLE users ADD COLUMN family_before_delete bigint;

-- Семья без участников удаляется через 30 дней (со всем журналом).
ALTER TABLE families ADD COLUMN empty_since timestamptz;

-- Код входа на почту: один действующий на адрес, 10 минут, 5 попыток. В базе — только SHA-256 кода.
CREATE TABLE login_codes (
    email      text PRIMARY KEY,
    code_hash  bytea NOT NULL,
    expires_at timestamptz NOT NULL,
    attempts   int NOT NULL DEFAULT 0,
    sent_at    timestamptz NOT NULL DEFAULT now()
);

-- Отправленные письма — для пределов «не чаще…»: на адрес, с одного IP и всего (хранятся сутки).
CREATE TABLE login_sends (
    email   text NOT NULL,
    ip      text,
    sent_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX login_sends_email ON login_sends (email, sent_at);
CREATE INDEX login_sends_ip ON login_sends (ip, sent_at);
CREATE INDEX login_sends_time ON login_sends (sent_at);

-- Приглашение в семью: код из 6 цифр, действует 24 часа, один раз.
CREATE TABLE invites (
    code       text PRIMARY KEY,
    family_id  bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    created_by bigint REFERENCES users (id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    used_by    bigint REFERENCES users (id) ON DELETE SET NULL,
    used_at    timestamptz
);
CREATE INDEX invites_family ON invites (family_id);

-- Неверно введённые коды приглашений — защита от перебора (хранятся сутки).
CREATE TABLE invite_failures (
    user_id   bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    failed_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX invite_failures_user ON invite_failures (user_id, failed_at);
CREATE INDEX invite_failures_time ON invite_failures (failed_at);
