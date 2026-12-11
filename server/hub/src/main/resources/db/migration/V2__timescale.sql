-- Use TimescaleDB when the server has it: the sample table becomes a hypertable and older data is
-- compressed. Plain PostgreSQL works too; queries don't depend on Timescale functions.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'timescaledb') THEN
        CREATE EXTENSION IF NOT EXISTS timescaledb;
        PERFORM create_hypertable('sample', 'ts', chunk_time_interval => INTERVAL '7 days', migrate_data => true);
        ALTER TABLE sample SET (timescaledb.compress, timescaledb.compress_segmentby = 'device_id');
        PERFORM add_compression_policy('sample', INTERVAL '30 days');
    END IF;
END
$$;
