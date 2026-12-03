-- Сервер Planovo, схема 1 (шаг 10.1 ТЗ «Planovo для двоих»).
-- Сервер — почтальон между телефонами: хранит журнал изменений семьи и раздаёт его по порядку.
-- Содержимое изменений он не разбирает (payload — текст, позже — зашифрованный).

-- Человек. Вход (почта или Apple) — на шаге 10.2.
CREATE TABLE users (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email      text UNIQUE,
    apple_sub  text UNIQUE,
    name       text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now()
);

-- Семья — один общий бюджет. head — номер последнего изменения в её журнале: новые номера выдаются
-- под блокировкой этой строки, поэтому номера идут без пропусков и в порядке фиксации.
CREATE TABLE families (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id   bigint REFERENCES users (id) ON DELETE SET NULL,
    head       bigint NOT NULL DEFAULT 0 CHECK (head >= 0),
    created_at timestamptz NOT NULL DEFAULT now()
);

-- Участник семьи. Один человек — в одной семье (несколько бюджетов у человека — не сейчас).
CREATE TABLE members (
    user_id   bigint PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    family_id bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    joined_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX members_family ON members (family_id);

-- Телефон, на котором вошли. Токен входа хранится только как SHA-256: утечка базы не даёт войти.
-- node — номер телефона в приложении (узел гибридных часов).
CREATE TABLE devices (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    node         bigint NOT NULL,
    platform     text NOT NULL CHECK (platform IN ('android', 'ios')),
    token_hash   bytea NOT NULL UNIQUE,
    push_token   text,
    created_at   timestamptz NOT NULL DEFAULT now(),
    last_seen_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX devices_user ON devices (user_id);

-- Журнал изменений семьи. seq — порядковый номер в семье (1, 2, 3… без пропусков), change_id — номер
-- изменения с телефона: повторная отправка того же изменения его не задвоит.
-- Автор и телефон остаются в истории и после выхода (тогда — пусто).
CREATE TABLE changes (
    family_id   bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    seq         bigint NOT NULL,
    change_id   bigint NOT NULL,
    hlc         text NOT NULL,
    author_id   bigint REFERENCES users (id) ON DELETE SET NULL,
    device_id   bigint REFERENCES devices (id) ON DELETE SET NULL,
    record_keys text[] NOT NULL,
    payload     text NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (family_id, seq),
    UNIQUE (family_id, change_id)
);
