-- Readings from before the activity was recorded (V4) get it from their power, by the same rules the
-- battery's state follows, so grid outages and passthrough show for the whole history: discharging
-- into the house is Discharging; discharging with no grid (into the backup socket only) is Backup, the
-- outage; charging is Charging; the backup socket fed while the battery rests is Bypass; else Standby.
-- 50 W is above the readings' noise (about ±25 W at rest).
UPDATE sample SET activity = CASE
    WHEN battery_w <= -50 AND grid_w > 0 THEN 'Discharging'
    WHEN battery_w <= -50 THEN 'Backup'
    WHEN battery_w >= 50 THEN 'Charging'
    WHEN backup_w > 0 THEN 'Bypass'
    ELSE 'Standby'
END
WHERE activity IS NULL AND battery_w IS NOT NULL;
