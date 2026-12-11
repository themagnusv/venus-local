-- What the battery was doing with each reading (a BatteryActivity name: Charging, Backup, Bypass, ...),
-- for grid outages and for telling passthrough from delivered energy. Null in rows from before.
ALTER TABLE sample ADD COLUMN activity TEXT;
