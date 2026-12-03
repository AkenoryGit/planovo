-- Сервер Planovo, схема 3 (этап 14.5): отчёты о сбоях. Без сумм, названий и заметок — их чистит приложение
-- и ещё раз сервер (core/io/Crashes). Хранятся 90 дней; адрес (IP) — только для предела «20 в час», стирается
-- через сутки.
CREATE TABLE crash_reports (
    id          bigserial PRIMARY KEY,
    received_at timestamptz NOT NULL DEFAULT now(),
    fingerprint text NOT NULL,
    platform    text NOT NULL,
    version     text NOT NULL,
    build       int NOT NULL,
    device      text NOT NULL,
    os          text NOT NULL,
    happened_at text NOT NULL,
    error       text NOT NULL,
    stack       text NOT NULL,
    ip          text
);
CREATE INDEX crash_reports_fingerprint ON crash_reports (fingerprint, received_at);
CREATE INDEX crash_reports_ip ON crash_reports (ip, received_at);
CREATE INDEX crash_reports_time ON crash_reports (received_at);
