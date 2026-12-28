-- Сервер Planovo, схема 5: помощник — ChatGPT или Claude, подключённые к бюджету семьи (MCP).

-- Программа, которая просит доступ: регистрируется сама (OAuth, RFC 7591). Секрет — только SHA-256.
CREATE TABLE assistant_clients (
    id            text PRIMARY KEY,
    name          text NOT NULL,
    redirect_uris text[] NOT NULL,
    auth_method   text NOT NULL,
    secret_hash   bytea,
    created_at    timestamptz NOT NULL DEFAULT now()
);

-- Подключение человека. Семья не записана: её смотрим при каждом обращении — вышел из семьи, и доступа нет.
-- zone — часовой пояс браузера при входе: по нему помощник знает, какое сегодня число.
-- Код и ключи — только SHA-256. unproven — новыми ключами ещё не пользовались (ответ мог потеряться).
CREATE TABLE assistant_connections (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    client_id    text NOT NULL REFERENCES assistant_clients (id) ON DELETE CASCADE,
    name         text NOT NULL,
    zone         text NOT NULL,
    redirect_uri text NOT NULL,
    code_hash    bytea UNIQUE,
    code_until   timestamptz,
    challenge    text,
    access_hash  bytea UNIQUE,
    access_until timestamptz,
    refresh_hash bytea UNIQUE,
    unproven     boolean NOT NULL DEFAULT false,
    created_at   timestamptz NOT NULL DEFAULT now(),
    used_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX assistant_connections_user ON assistant_connections (user_id);
CREATE INDEX assistant_connections_client ON assistant_connections (client_id);

-- Уже обменянные ключи продления: повтор сразу — потерянный ответ, повтор позже — ключ украден.
CREATE TABLE assistant_spent_refresh (
    hash          bytea PRIMARY KEY,
    connection_id bigint NOT NULL REFERENCES assistant_connections (id) ON DELETE CASCADE,
    spent_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX assistant_spent_refresh_connection ON assistant_spent_refresh (connection_id);

-- Что помощник записал в бюджет. undo — обратная правка; labels — метки записей после действия, was — до него:
-- отменить можно, пока эти записи никто не менял. Повтор того же запроса (request_hash) — прежний ответ.
CREATE TABLE assistant_actions (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    family_id       bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    user_id         bigint REFERENCES users (id) ON DELETE SET NULL,
    connection_name text NOT NULL,
    title           text NOT NULL,
    request_hash    bytea NOT NULL,
    answer          text NOT NULL,
    undo            text NOT NULL,
    labels          text NOT NULL,
    was             text NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    undone_at       timestamptz
);
CREATE INDEX assistant_actions_family ON assistant_actions (family_id, id);

-- Разбор выписки до записи: строки и ответы человека (draft) и чем кончился последний показанный разбор (shown).
-- action_id — чем записан; действие отменили — разбор снова можно записать.
CREATE TABLE assistant_reviews (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    family_id  bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    user_id    bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    draft      text NOT NULL,
    shown      text NOT NULL,
    action_id  bigint REFERENCES assistant_actions (id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX assistant_reviews_family ON assistant_reviews (family_id);
CREATE INDEX assistant_reviews_action ON assistant_reviews (action_id);

-- Строки выписок, с которыми уже решили: повторная или пересекающаяся выписка их не задвоит. Живут дольше
-- самих действий. target — операция бюджета, куда строка попала; пусто — решили не учитывать. replaced_by — действие,
-- которое разобрало строку заново: отменят его — вернётся прежнее решение.
CREATE TABLE assistant_rows (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    family_id   bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    action_id   bigint REFERENCES assistant_actions (id) ON DELETE SET NULL,
    account     text NOT NULL,
    day         date NOT NULL,
    kopecks     bigint NOT NULL,
    text        text NOT NULL,
    category_id bigint,
    target      text,
    replaced_by bigint REFERENCES assistant_actions (id) ON DELETE CASCADE
);
CREATE INDEX assistant_rows_family ON assistant_rows (family_id, day);
CREATE INDEX assistant_rows_action ON assistant_rows (action_id);
CREATE INDEX assistant_rows_replaced ON assistant_rows (replaced_by);
