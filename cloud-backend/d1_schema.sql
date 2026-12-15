CREATE TABLE IF NOT EXISTS bookmarks (
    user_id    TEXT NOT NULL,
    id         TEXT NOT NULL,
    parent_id  TEXT,
    title      TEXT NOT NULL,
    url        TEXT NOT NULL,
    is_folder  INTEGER NOT NULL DEFAULT 0,
    deleted    INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, id)
);
CREATE INDEX IF NOT EXISTS idx_bookmarks_user_updated ON bookmarks(user_id, updated_at);

CREATE TABLE IF NOT EXISTS history (
    user_id     TEXT NOT NULL,
    url         TEXT NOT NULL,
    title       TEXT NOT NULL,
    visit_count INTEGER NOT NULL DEFAULT 1,
    deleted     INTEGER NOT NULL DEFAULT 0,
    updated_at  INTEGER NOT NULL,
    PRIMARY KEY (user_id, url)
);
CREATE INDEX IF NOT EXISTS idx_history_user_updated ON history(user_id, updated_at);

CREATE TABLE IF NOT EXISTS passwords (
    user_id    TEXT NOT NULL,
    id         TEXT NOT NULL,
    origin     TEXT NOT NULL,
    ciphertext TEXT NOT NULL,
    salt       TEXT NOT NULL,
    deleted    INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, id)
);
CREATE INDEX IF NOT EXISTS idx_passwords_user_updated ON passwords(user_id, updated_at);

CREATE TABLE IF NOT EXISTS user_settings (
    user_id    TEXT PRIMARY KEY,
    payload    TEXT NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS devices (
    user_id      TEXT NOT NULL,
    device_id    TEXT NOT NULL,
    device_name  TEXT NOT NULL,
    last_seen_at INTEGER NOT NULL,
    deleted      INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (user_id, device_id)
);
CREATE INDEX IF NOT EXISTS idx_devices_user_seen ON devices(user_id, last_seen_at);
