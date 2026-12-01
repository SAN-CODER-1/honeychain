-- Honey Chain — clearly labelled sample data seed
-- Applied to Supabase on 2026-11-28 via Supabase MCP execute_sql.
-- Every seeded domain record is marked with [SAMPLE-DATA] in notes/description or
-- uses a SAMPLE-* code / SAMPLE-DATA-v1 model version. No blockchain anchors,
-- transaction hashes, contract addresses, or verified results are created.

-- 1. Existing test data is explicitly relabelled as local sample data.
UPDATE public.profiles
SET full_name = 'Honey Chain Test Beekeeper', updated_at = now()
WHERE email = 'module1-test@honeychain.app';

UPDATE public.apiaries
SET description = '[SAMPLE-DATA] Local sample apiary used for UI verification.',
    city = 'Chennai', state = 'Tamil Nadu', country = 'India', updated_at = now()
WHERE id = 'aa3fc2ae-6634-430d-af4a-c504e467da52';

UPDATE public.hives
SET notes = '[SAMPLE-DATA] Locally seeded sample telemetry and events.',
    installation_date = DATE '2026-01-15', hive_type = 'Langstroth', updated_at = now()
WHERE id = '7b313423-dee6-429b-a73a-3f05c0d63f2f';

-- 2. Additional sample apiaries, hives and devices owned by the test profile.
INSERT INTO public.apiaries (id, name, description, location, address, city, state, country, latitude, longitude, created_by)
SELECT gen_random_uuid(), 'Sample Apiary - West',
       '[SAMPLE-DATA] Local sample apiary used for UI verification.',
       'Chennai West', '12 Sample Street, Chennai West', 'Chennai', 'Tamil Nadu', 'India',
       13.0827, 80.2707, p.id
FROM public.profiles p
WHERE p.email = 'module1-test@honeychain.app'
  AND NOT EXISTS (SELECT 1 FROM public.apiaries WHERE name = 'Sample Apiary - West');

INSERT INTO public.apiaries (id, name, description, location, address, city, state, country, latitude, longitude, created_by)
SELECT gen_random_uuid(), 'Sample Apiary - East',
       '[SAMPLE-DATA] Local sample apiary used for UI verification.',
       'Chennai East', '18 Sample Street, Chennai East', 'Chennai', 'Tamil Nadu', 'India',
       13.1058, 80.2874, p.id
FROM public.profiles p
WHERE p.email = 'module1-test@honeychain.app'
  AND NOT EXISTS (SELECT 1 FROM public.apiaries WHERE name = 'Sample Apiary - East');

INSERT INTO public.hives (id, apiary_id, hive_code, name, status, hive_type, installation_date, notes)
SELECT gen_random_uuid(), a.id, 'SAMPLE-HIVE-002', 'Hive 2', 'healthy', 'Langstroth', DATE '2026-02-02',
       '[SAMPLE-DATA] Locally seeded sample telemetry and events.'
FROM public.apiaries a
WHERE a.name = 'Sample Apiary - West'
  AND NOT EXISTS (SELECT 1 FROM public.hives WHERE hive_code = 'SAMPLE-HIVE-002');

INSERT INTO public.hives (id, apiary_id, hive_code, name, status, hive_type, installation_date, notes)
SELECT gen_random_uuid(), a.id, 'SAMPLE-HIVE-003', 'Hive 3', 'warning', 'Langstroth', DATE '2026-02-18',
       '[SAMPLE-DATA] Locally seeded sample telemetry and events.'
FROM public.apiaries a
WHERE a.name = 'Sample Apiary - East'
  AND NOT EXISTS (SELECT 1 FROM public.hives WHERE hive_code = 'SAMPLE-HIVE-003');

INSERT INTO public.hives (id, apiary_id, hive_code, name, status, hive_type, installation_date, notes)
SELECT gen_random_uuid(), a.id, 'SAMPLE-HIVE-004', 'Hive 4', 'healthy', 'Top-bar', DATE '2026-03-05',
       '[SAMPLE-DATA] Locally seeded sample telemetry and events.'
FROM public.apiaries a
WHERE a.name = 'Sample Apiary - East'
  AND NOT EXISTS (SELECT 1 FROM public.hives WHERE hive_code = 'SAMPLE-HIVE-004');

INSERT INTO public.devices (id, device_code, hive_id, device_name, status, last_seen_at)
SELECT gen_random_uuid(), code, h.id, name, 'active', now()
FROM (VALUES
  ('ESP32-SAMPLE-002', 'Sample ESP32 002', 'SAMPLE-HIVE-002'),
  ('ESP32-SAMPLE-003', 'Sample ESP32 003', 'SAMPLE-HIVE-003'),
  ('ESP32-SAMPLE-004', 'Sample ESP32 004', 'SAMPLE-HIVE-004')
) AS d(code, name, hive_code)
JOIN public.hives h ON h.hive_code = d.hive_code
WHERE NOT EXISTS (SELECT 1 FROM public.devices x WHERE x.device_code = d.code);

UPDATE public.devices
SET last_seen_at = now(), status = 'active', updated_at = now()
WHERE device_code IN ('ESP32-001', 'ESP32-SAMPLE-002', 'ESP32-SAMPLE-003', 'ESP32-SAMPLE-004');

-- 3. Seven days of deterministic 10-minute telemetry aggregates.
WITH sample_hives AS (
  SELECT h.id AS hive_id, h.hive_code, d.id AS device_id,
         (hashtext(h.hive_code) % 7) AS offset_bucket
  FROM public.hives h
  JOIN public.devices d ON d.hive_id = h.id
  WHERE COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
), buckets AS (
  SELECT generate_series(
    date_trunc('hour', now()) - interval '7 days',
    date_trunc('hour', now()),
    interval '10 minutes'
  ) AS window_start
)
INSERT INTO public.sensor_10min_aggregates (
  device_id, hive_id, window_start, window_end,
  temperature_avg, temperature_min, temperature_max, temperature_sample_count,
  humidity_avg, humidity_min, humidity_max, humidity_sample_count,
  weight_avg_kg, weight_min_kg, weight_max_kg, weight_sample_count,
  door_open_sample_count, last_door_open, last_recorded_at, sample_count, calculated_at
)
SELECT s.device_id, s.hive_id, b.window_start, b.window_start + interval '10 minutes',
  round((32.5 + 2.4 * sin((extract(epoch FROM b.window_start) / 3600.0) + s.offset_bucket))::numeric, 2),
  round((31.0 + 2.4 * sin((extract(epoch FROM b.window_start) / 3600.0) + s.offset_bucket))::numeric, 2),
  round((34.0 + 2.4 * sin((extract(epoch FROM b.window_start) / 3600.0) + s.offset_bucket))::numeric, 2),
  6,
  round((61.5 + 5.5 * cos((extract(epoch FROM b.window_start) / 5400.0) + s.offset_bucket))::numeric, 2),
  round((59.0 + 5.5 * cos((extract(epoch FROM b.window_start) / 5400.0) + s.offset_bucket))::numeric, 2),
  round((64.0 + 5.5 * cos((extract(epoch FROM b.window_start) / 5400.0) + s.offset_bucket))::numeric, 2),
  6,
  round((41.0 + 0.00035 * extract(epoch FROM b.window_start - (date_trunc('hour', now()) - interval '7 days')) + 0.35 * sin((extract(epoch FROM b.window_start) / 7200.0) + s.offset_bucket))::numeric, 3),
  round((40.6 + 0.00035 * extract(epoch FROM b.window_start - (date_trunc('hour', now()) - interval '7 days')) + 0.35 * sin((extract(epoch FROM b.window_start) / 7200.0) + s.offset_bucket))::numeric, 3),
  round((41.4 + 0.00035 * extract(epoch FROM b.window_start - (date_trunc('hour', now()) - interval '7 days')) + 0.35 * sin((extract(epoch FROM b.window_start) / 7200.0) + s.offset_bucket))::numeric, 3),
  6,
  CASE WHEN (floor(extract(epoch FROM b.window_start) / 600)::bigint + s.offset_bucket) % 12 = 0 THEN 1 ELSE 0 END,
  CASE WHEN (floor(extract(epoch FROM b.window_start) / 600)::bigint + s.offset_bucket) % 12 = 0 THEN true ELSE false END,
  b.window_start + interval '9 minutes',
  6,
  now()
FROM sample_hives s
CROSS JOIN buckets b
ON CONFLICT (hive_id, device_id, window_start) DO NOTHING;

-- 4. Openings, hive events, device health, advisory observations and device state.
WITH sample AS (
  SELECT h.id AS hive_id, d.id AS device_id, h.hive_code, (hashtext(h.hive_code) % 3) AS off
  FROM public.hives h JOIN public.devices d ON d.hive_id = h.id
  WHERE COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
)
INSERT INTO public.hive_openings (id, hive_id, device_id, opening_type, opening_reason, opened_at, closed_at)
SELECT gen_random_uuid(), s.hive_id, s.device_id, 'inspection', 'Routine Inspection',
       now() - ((3 + s.off)::text || ' days')::interval,
       now() - ((3 + s.off)::text || ' days')::interval + interval '12 minutes'
FROM sample s
ON CONFLICT (hive_id, opened_at, opening_type) DO NOTHING;

WITH sample AS (
  SELECT h.id AS hive_id, d.id AS device_id, h.hive_code, (hashtext(h.hive_code) % 3) AS off
  FROM public.hives h JOIN public.devices d ON d.hive_id = h.id
  WHERE COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
)
INSERT INTO public.hive_openings (id, hive_id, device_id, opening_type, opening_reason, opened_at, closed_at)
SELECT gen_random_uuid(), s.hive_id, s.device_id, 'queen_check', 'Queen Check',
       now() - ((6 + s.off)::text || ' days')::interval,
       now() - ((6 + s.off)::text || ' days')::interval + interval '8 minutes'
FROM sample s
ON CONFLICT (hive_id, opened_at, opening_type) DO NOTHING;

WITH sample AS (
  SELECT h.id AS hive_id, h.hive_code, (hashtext(h.hive_code) % 3) AS off
  FROM public.hives h WHERE COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
)
INSERT INTO public.hive_events (id, hive_id, event_type, description, event_data, source, occurred_at)
SELECT gen_random_uuid(), s.hive_id, 'inspection',
       '[SAMPLE-DATA] Routine inspection recorded for local UI verification.',
       jsonb_build_object('sample', true), 'user',
       now() - ((2 + s.off)::text || ' days')::interval
FROM sample s
ON CONFLICT (hive_id, occurred_at, event_type) DO NOTHING;

WITH sample AS (
  SELECT h.id AS hive_id, d.id AS device_id, h.hive_code, (hashtext(h.hive_code) % 3) AS off
  FROM public.hives h JOIN public.devices d ON d.hive_id = h.id
  WHERE COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
), hours AS (
  SELECT generate_series(now() - interval '24 hours', now(), interval '1 hour') AS recorded_at
)
INSERT INTO public.device_health (
  device_id, battery_voltage, wifi_rssi, battery_percentage, signal_strength,
  uptime_seconds, device_status, recorded_at, received_at
)
SELECT s.device_id,
       round((3.7 + 0.1 * sin(extract(epoch FROM h.recorded_at) / 3600))::numeric, 2),
       (-58 - s.off), (87 - s.off)::smallint, (-58 - s.off),
       (86400 + s.off * 3600)::bigint, 'online', h.recorded_at,
       h.recorded_at + interval '2 seconds'
FROM sample s CROSS JOIN hours h
ON CONFLICT (device_id, recorded_at) DO NOTHING;
-- NOTE: aggregate_sensor_windows() buckets and deletes older device_health rows by design.

WITH sample AS (
  SELECT h.id AS hive_id, d.id AS device_id, h.hive_code, (hashtext(h.hive_code) % 3) AS off
  FROM public.hives h JOIN public.devices d ON d.hive_id = h.id
  WHERE COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
)
INSERT INTO public.ai_observations (
  id, hive_id, device_id, observation_type, queen_detected, bee_count, confidence,
  model_version, result_data, observed_at
)
SELECT gen_random_uuid(), s.hive_id, s.device_id, 'bee_activity', true,
       280 + s.off * 35, round((0.72 + s.off * 0.03)::numeric, 2), 'SAMPLE-DATA-v1',
       jsonb_build_object('sample', true, 'traffic', 'moderate', 'advisory', true),
       now() - ((1 + s.off)::text || ' hours')::interval
FROM sample s
ON CONFLICT (hive_id, observed_at, observation_type) DO NOTHING;

WITH sample AS (
  SELECT h.id AS hive_id, d.id AS device_id
  FROM public.hives h JOIN public.devices d ON d.hive_id = h.id
  WHERE COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
)
INSERT INTO public.device_state (device_id, last_door_open, last_servo_angle, last_actuator_status, updated_at)
SELECT s.device_id, false, 0, 'closed', now() FROM sample s
ON CONFLICT (device_id) DO UPDATE
SET last_door_open = EXCLUDED.last_door_open,
    last_servo_angle = EXCLUDED.last_servo_angle,
    last_actuator_status = EXCLUDED.last_actuator_status,
    updated_at = EXCLUDED.updated_at;

-- 5. Confirmed sample harvests and traceable sample batches.
INSERT INTO public.harvests (id, hive_id, harvest_code, harvest_date, quantity_kg, harvested_by, notes)
SELECT gen_random_uuid(), h.id, 'HARVEST-SAMPLE-001', now() - interval '18 days', 12.4, p.id,
       '[SAMPLE-DATA] Locally seeded confirmed harvest.'
FROM public.hives h CROSS JOIN public.profiles p
WHERE h.hive_code = 'HIVE-001' AND p.email = 'module1-test@honeychain.app'
  AND NOT EXISTS (SELECT 1 FROM public.harvests WHERE harvest_code = 'HARVEST-SAMPLE-001');

INSERT INTO public.harvests (id, hive_id, harvest_code, harvest_date, quantity_kg, harvested_by, notes)
SELECT gen_random_uuid(), h.id, 'HARVEST-SAMPLE-002', now() - interval '11 days', 9.8, p.id,
       '[SAMPLE-DATA] Locally seeded confirmed harvest.'
FROM public.hives h CROSS JOIN public.profiles p
WHERE h.hive_code = 'SAMPLE-HIVE-002' AND p.email = 'module1-test@honeychain.app'
  AND NOT EXISTS (SELECT 1 FROM public.harvests WHERE harvest_code = 'HARVEST-SAMPLE-002');

INSERT INTO public.honey_batches (id, batch_code, public_id, total_quantity_kg, status, created_by)
SELECT gen_random_uuid(), 'HNY-SAMPLE-001', gen_random_uuid(), 12.4, 'packaged', p.id
FROM public.profiles p
WHERE p.email = 'module1-test@honeychain.app'
  AND NOT EXISTS (SELECT 1 FROM public.honey_batches WHERE batch_code = 'HNY-SAMPLE-001');

INSERT INTO public.honey_batches (id, batch_code, public_id, total_quantity_kg, status, created_by)
SELECT gen_random_uuid(), 'HNY-SAMPLE-002', gen_random_uuid(), 9.8, 'quality_check', p.id
FROM public.profiles p
WHERE p.email = 'module1-test@honeychain.app'
  AND NOT EXISTS (SELECT 1 FROM public.honey_batches WHERE batch_code = 'HNY-SAMPLE-002');

INSERT INTO public.batch_harvests (id, batch_id, harvest_id, quantity_used_kg)
SELECT gen_random_uuid(), b.id, h.id, h.quantity_kg
FROM public.honey_batches b JOIN public.harvests h ON h.harvest_code = 'HARVEST-SAMPLE-001'
WHERE b.batch_code = 'HNY-SAMPLE-001'
  AND NOT EXISTS (SELECT 1 FROM public.batch_harvests WHERE batch_id = b.id AND harvest_id = h.id);

INSERT INTO public.batch_harvests (id, batch_id, harvest_id, quantity_used_kg)
SELECT gen_random_uuid(), b.id, h.id, h.quantity_kg
FROM public.honey_batches b JOIN public.harvests h ON h.harvest_code = 'HARVEST-SAMPLE-002'
WHERE b.batch_code = 'HNY-SAMPLE-002'
  AND NOT EXISTS (SELECT 1 FROM public.batch_harvests WHERE batch_id = b.id AND harvest_id = h.id);

WITH batches AS (
  SELECT id, batch_code, batch_code AS code, created_at FROM public.honey_batches
  WHERE batch_code LIKE 'HNY-SAMPLE-%'
), actor AS (
  SELECT id FROM public.profiles WHERE email = 'module1-test@honeychain.app' LIMIT 1
), events(event_type, source, days) AS (
  VALUES ('harvest','user',18), ('curing','system',16), ('dehydration','system',14),
         ('capping','system',12), ('quality_screening','lab',9), ('processing','user',6),
         ('packaging','user',3), ('blockchain','system',1)
)
INSERT INTO public.batch_events (id, batch_id, event_type, description, event_data, source, actor_id, occurred_at)
SELECT gen_random_uuid(), b.id, e.event_type,
       '[SAMPLE-DATA] ' || CASE e.event_type
         WHEN 'blockchain' THEN 'Canonical fingerprint prepared; not anchored on-chain.'
         ELSE 'Sample traceability event for local UI verification.' END,
       jsonb_build_object('sample', true, 'batch_code', b.code),
       e.source, a.id, b.created_at - (e.days::text || ' days')::interval
FROM batches b CROSS JOIN events e CROSS JOIN actor a
ON CONFLICT (batch_id, occurred_at, event_type) DO NOTHING;

WITH batches AS (
  SELECT id, batch_code, created_at FROM public.honey_batches WHERE batch_code LIKE 'HNY-SAMPLE-%'
)
INSERT INTO public.batch_quality_screenings (
  id, batch_id, moisture_percent, ph, conductivity, result, screening_method,
  confidence, screening_data, screened_at
)
SELECT gen_random_uuid(), b.id,
       CASE WHEN b.batch_code = 'HNY-SAMPLE-001' THEN 17.2 ELSE 18.1 END,
       CASE WHEN b.batch_code = 'HNY-SAMPLE-001' THEN 4.1 ELSE 4.3 END,
       CASE WHEN b.batch_code = 'HNY-SAMPLE-001' THEN 0.58 ELSE 0.63 END,
       'SAMPLE-NORMAL', 'sample refractometer and pH strip (not lab-certified)', 0.8,
       jsonb_build_object('sample', true, 'advisory', true),
       b.created_at - interval '9 days'
FROM batches b
ON CONFLICT (batch_id, screened_at) DO NOTHING;

WITH batches AS (
  SELECT id, batch_code, created_at FROM public.honey_batches WHERE batch_code LIKE 'HNY-SAMPLE-%'
), actor AS (
  SELECT id FROM public.profiles WHERE email = 'module1-test@honeychain.app' LIMIT 1
)
INSERT INTO public.quality_tests (
  id, batch_id, moisture_percent, ph, hmf, conductivity, purity_status, lab_name,
  certificate_path, test_data, tested_at
)
SELECT gen_random_uuid(), b.id, 17.2, 4.1, 4.8, 0.58, 'SAMPLE-PENDING',
       'SAMPLE LAB - not accredited', NULL,
       jsonb_build_object('sample', true, 'lab_certified', false),
       b.created_at - interval '9 days'
FROM batches b CROSS JOIN actor a
ON CONFLICT (batch_id, tested_at) DO NOTHING;

WITH actor AS (
  SELECT id FROM public.profiles WHERE email = 'module1-test@honeychain.app' LIMIT 1
)
INSERT INTO public.processing_records (
  id, batch_id, processing_type, input_kg, output_kg, temperature, operator_id, processing_data, processed_at
)
SELECT gen_random_uuid(), b.id, 'straining and bottling', b.total_quantity_kg,
       b.total_quantity_kg - 0.2, 24.5, a.id,
       jsonb_build_object('sample', true), b.created_at - interval '6 days'
FROM public.honey_batches b CROSS JOIN actor a
WHERE b.batch_code LIKE 'HNY-SAMPLE-%'
ON CONFLICT (batch_id, processed_at) DO NOTHING;

INSERT INTO public.packaging_lots (id, batch_id, package_code, package_size_g, package_count, packaging_date, seal_code_hash)
SELECT gen_random_uuid(), b.id, 'PKG-' || b.batch_code, 500, 24,
       b.created_at - interval '3 days', 'SAMPLE-SEAL-' || b.batch_code
FROM public.honey_batches b
WHERE b.batch_code LIKE 'HNY-SAMPLE-%'
  AND NOT EXISTS (SELECT 1 FROM public.packaging_lots WHERE package_code = 'PKG-' || b.batch_code);

-- A real SHA-256 fingerprint is stored, but there is deliberately NO anchor row.
-- The fingerprint is of the compact, key-sorted JSON that the backend recomputes
-- (Jackson ORDER_MAP_ENTRIES_BY_KEYS), not of PostgreSQL's spaced jsonb::text.
WITH batches AS (
  SELECT b.id, b.batch_code, b.public_id, b.status, b.total_quantity_kg,
         h.harvest_code, h.harvest_date
  FROM public.honey_batches b
  LEFT JOIN public.batch_harvests bh ON bh.batch_id = b.id
  LEFT JOIN public.harvests h ON h.id = bh.harvest_id
  WHERE b.batch_code LIKE 'HNY-SAMPLE-%'
), snapshot AS (
  SELECT id, batch_code, public_id, status, total_quantity_kg, harvest_code, harvest_date,
         jsonb_build_object(
           'batch_code', batch_code, 'public_id', public_id, 'status', status,
           'quantity_kg', total_quantity_kg, 'harvest_code', harvest_code,
           'harvest_date', harvest_date, 'sample', true
         ) AS snapshot_json
  FROM batches
), canonical AS (
  SELECT id, snapshot_json,
         ('{"batch_code":' || to_json(snapshot_json->>'batch_code')::text
          || ',"harvest_code":' || to_json(snapshot_json->>'harvest_code')::text
          || ',"harvest_date":' || to_json(snapshot_json->>'harvest_date')::text
          || ',"public_id":' || to_json(snapshot_json->>'public_id')::text
          || ',"quantity_kg":' || (snapshot_json->>'quantity_kg')::double precision::text
          || ',"sample":true'
          || ',"status":' || to_json(snapshot_json->>'status')::text || '}') AS canonical_text
  FROM snapshot
)
INSERT INTO public.blockchain_records (
  id, batch_id, data_hash, hash_algorithm, metadata, snapshot_json, snapshot_version
)
SELECT gen_random_uuid(), c.id, encode(digest(c.canonical_text, 'sha256'), 'hex'), 'SHA-256',
       jsonb_build_object('sample', true, 'status', 'not_anchored', 'network', 'Polygon Amoy Testnet'),
       c.snapshot_json, 1
FROM canonical c
ON CONFLICT (batch_id) DO NOTHING;
