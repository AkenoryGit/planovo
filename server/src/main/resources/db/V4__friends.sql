-- Сервер Planovo, схема 4 (этап 21): друзья. Дружат семьи — ранг у семьи общий. Друзья видят только карточку:
-- имя для друзей, ранг и шаги (сколько из скольких и сколько за месяц). Никаких сумм, долгов и трат сервер
-- для друзей не хранит. Вызов — только название и «держится» или «сорвался».

-- Карточка семьи для друзей; нет строки — семья друзьям не показывается (выключено в настройках).
CREATE TABLE friend_cards (
    family_id   bigint PRIMARY KEY REFERENCES families (id) ON DELETE CASCADE,
    name        text NOT NULL,
    rank        int NOT NULL CHECK (rank BETWEEN 0 AND 10),
    steps_done  int NOT NULL CHECK (steps_done >= 0),
    steps_total int NOT NULL CHECK (steps_total >= 0),
    month       text NOT NULL,
    month_steps int NOT NULL CHECK (month_steps >= 0),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

-- Дружба двух семей: a < b, одна строка на пару.
CREATE TABLE friendships (
    a          bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    b          bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (a, b),
    CHECK (a < b)
);
CREATE INDEX friendships_b ON friendships (b);

-- Приглашение в друзья: 6 цифр, 7 дней, один раз. Неудачные попытки — в invite_failures (общий предел).
CREATE TABLE friend_invites (
    code       text PRIMARY KEY,
    family_id  bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    created_by bigint REFERENCES users (id) ON DELETE SET NULL,
    expires_at timestamptz NOT NULL,
    used_at    timestamptz
);

-- Вызов на месяц («декабрь без доставки еды»): видят создатель и его друзья.
CREATE TABLE challenges (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    family_id  bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    title      text NOT NULL,
    month      text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX challenges_month ON challenges (month);

CREATE TABLE challenge_members (
    challenge_id bigint NOT NULL REFERENCES challenges (id) ON DELETE CASCADE,
    family_id    bigint NOT NULL REFERENCES families (id) ON DELETE CASCADE,
    failed       boolean NOT NULL DEFAULT false,
    updated_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (challenge_id, family_id)
);
