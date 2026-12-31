-- What two servers need to keep the same history: an id for each event that both know it by (filled
-- in at start for older rows), when a battery was renamed, and which batteries were removed, so the
-- other server doesn't bring them back. Only additions: an earlier version still runs on this schema.
ALTER TABLE event ADD COLUMN uid TEXT;
CREATE UNIQUE INDEX event_uid ON event (uid);
ALTER TABLE device ADD COLUMN name_at TIMESTAMPTZ;
CREATE TABLE removed_device (
    id         TEXT PRIMARY KEY,
    removed_at TIMESTAMPTZ NOT NULL
);
