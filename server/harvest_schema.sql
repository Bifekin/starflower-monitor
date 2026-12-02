PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS stats_meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS stats_devices (
    device_id TEXT PRIMARY KEY,
    device_name TEXT NOT NULL,
    updated_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS stats_plants (
    device_id TEXT NOT NULL,
    plant_id TEXT NOT NULL,
    plant_name TEXT NOT NULL,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (device_id, plant_id),
    FOREIGN KEY (device_id) REFERENCES stats_devices(device_id)
);
CREATE TABLE IF NOT EXISTS harvest_records (
    record_id TEXT PRIMARY KEY,
    device_id TEXT NOT NULL,
    plant_id TEXT NOT NULL,
    device_name TEXT NOT NULL,
    plant_name TEXT NOT NULL,
    slot TEXT NOT NULL,
    note TEXT NOT NULL DEFAULT '' CHECK (length(note) <= 1000),
    weight_kg REAL NOT NULL CHECK (weight_kg >= 0 AND weight_kg <= 1000000000),
    recorded_at INTEGER NOT NULL,
    first_recorded_at INTEGER NOT NULL,
    outcome TEXT NOT NULL CHECK (outcome IN ('pending','confirmed','not_removed','uncertain')),
    source TEXT NOT NULL CHECK (source IN ('tablet','manual')),
    attempt_count INTEGER NOT NULL CHECK (attempt_count > 0),
    tablet_version INTEGER NOT NULL DEFAULT 0,
    manual_override INTEGER NOT NULL DEFAULT 0 CHECK (manual_override IN (0,1)),
    deleted INTEGER NOT NULL DEFAULT 0 CHECK (deleted IN (0,1)),
    revision INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    FOREIGN KEY (device_id, plant_id) REFERENCES stats_plants(device_id, plant_id)
);
CREATE INDEX IF NOT EXISTS harvest_plant_time ON harvest_records(plant_name, recorded_at DESC);
CREATE INDEX IF NOT EXISTS harvest_device_time ON harvest_records(device_id, recorded_at DESC);
CREATE INDEX IF NOT EXISTS harvest_outcome ON harvest_records(deleted, outcome);

CREATE TABLE IF NOT EXISTS stats_change_log (
    seq INTEGER PRIMARY KEY AUTOINCREMENT,
    record_id TEXT NOT NULL,
    payload_json TEXT NOT NULL,
    changed_at INTEGER NOT NULL,
    FOREIGN KEY (record_id) REFERENCES harvest_records(record_id)
);
CREATE TABLE IF NOT EXISTS stats_operations (
    operation_id TEXT PRIMARY KEY,
    request_hash TEXT NOT NULL,
    result_json TEXT NOT NULL,
    created_at INTEGER NOT NULL
);

CREATE VIEW IF NOT EXISTS v_confirmed_harvests AS
SELECT record_id, device_id, plant_id, device_name, plant_name, slot,
       weight_kg, recorded_at, source, revision
FROM harvest_records WHERE deleted = 0 AND outcome = 'confirmed';
CREATE VIEW IF NOT EXISTS v_plant_weight_summary AS
SELECT plant_name, COUNT(*) AS fruit_count, AVG(weight_kg) AS average_kg,
       MIN(weight_kg) AS min_kg, MAX(weight_kg) AS max_kg,
       SUM(weight_kg) AS total_kg,
       MAX(0, AVG(weight_kg * weight_kg) - AVG(weight_kg) * AVG(weight_kg)) AS variance_kg2
FROM v_confirmed_harvests GROUP BY plant_name;
CREATE VIEW IF NOT EXISTS v_weight_distribution_10kg AS
SELECT plant_name, CAST(weight_kg / 10 AS INTEGER) * 10 AS lower_kg,
       COUNT(*) AS fruit_count
FROM v_confirmed_harvests GROUP BY plant_name, CAST(weight_kg / 10 AS INTEGER);
CREATE VIEW IF NOT EXISTS v_daily_harvests AS
SELECT plant_name, date(recorded_at / 1000, 'unixepoch', '+8 hours') AS harvest_date,
       COUNT(*) AS fruit_count, AVG(weight_kg) AS average_kg, SUM(weight_kg) AS total_kg
FROM v_confirmed_harvests
GROUP BY plant_name, date(recorded_at / 1000, 'unixepoch', '+8 hours');
