-- One BMS reading (`cd=14` over MQTT) every few minutes, in plain units. Small enough for a plain table.
CREATE TABLE bms_sample (
    device_id        TEXT        NOT NULL REFERENCES device (id) ON DELETE CASCADE,
    ts               TIMESTAMPTZ NOT NULL,
    voltage_v        REAL,
    current_a        REAL,
    soc              SMALLINT,
    capacity_wh      INTEGER,
    charge_voltage_v REAL,
    bms_temp_c       REAL,
    mosfet_temp_c    REAL,
    -- Cell sensors and cell voltages in the battery's order (b_tp1.., b_vo1..).
    cell_temps_c     REAL[],
    cells_mv         INTEGER[],
    error_code       INTEGER,
    warning_code     INTEGER,
    PRIMARY KEY (device_id, ts)
);
