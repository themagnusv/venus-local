-- Batteries the hub has seen.
CREATE TABLE device (
    id         TEXT PRIMARY KEY,
    name       TEXT        NOT NULL,
    model      TEXT        NOT NULL,
    host       TEXT,
    firmware   INTEGER,
    first_seen TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen  TIMESTAMPTZ
);

-- One reading per poll. Power in W with the app's sign conventions:
-- battery_w > 0 charging; grid_w > 0 delivering to the house/grid, < 0 drawing from the grid.
CREATE TABLE sample (
    device_id           TEXT        NOT NULL REFERENCES device (id) ON DELETE CASCADE,
    ts                  TIMESTAMPTZ NOT NULL,
    soc                 SMALLINT    NOT NULL,
    battery_w           INTEGER,
    grid_w              INTEGER,
    backup_w            INTEGER,
    solar_w             INTEGER,
    mode                TEXT,
    temperature_c       REAL,
    wifi_rssi           SMALLINT,
    -- The battery's own lifetime counters, kept for comparison; statistics integrate power instead.
    charged_total_wh    BIGINT,
    discharged_total_wh BIGINT,
    PRIMARY KEY (device_id, ts)
);

-- Alerts and other notable moments.
CREATE TABLE event (
    id        BIGSERIAL PRIMARY KEY,
    device_id TEXT        REFERENCES device (id) ON DELETE CASCADE,
    ts        TIMESTAMPTZ NOT NULL,
    kind      TEXT        NOT NULL,
    severity  TEXT        NOT NULL,
    title     TEXT        NOT NULL,
    message   TEXT        NOT NULL
);
CREATE INDEX event_device_ts ON event (device_id, ts DESC);
