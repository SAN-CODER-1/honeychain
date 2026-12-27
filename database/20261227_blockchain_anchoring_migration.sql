-- Blockchain anchoring hardening migration.
-- Additive and safe to re-run. Does not delete or modify existing records.

-- A batch may have multiple immutable snapshot versions. The previous unique
-- index on (batch_id) prevented re-anchoring after traceability data changed.
DROP INDEX IF EXISTS public.blockchain_records_unique_batch;

CREATE UNIQUE INDEX IF NOT EXISTS blockchain_records_batch_version_unique
  ON public.blockchain_records (batch_id, snapshot_version);

-- Integrity checks for snapshots and hashes.
DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
    WHERE conrelid = 'public.blockchain_records'::regclass
      AND conname = 'blockchain_records_snapshot_version_check'
  ) THEN
    ALTER TABLE public.blockchain_records
      ADD CONSTRAINT blockchain_records_snapshot_version_check
      CHECK (snapshot_version >= 1);
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
    WHERE conrelid = 'public.blockchain_records'::regclass
      AND conname = 'blockchain_records_data_hash_check'
  ) THEN
    ALTER TABLE public.blockchain_records
      ADD CONSTRAINT blockchain_records_data_hash_check
      CHECK (data_hash ~ '^[0-9a-f]{64}$');
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
    WHERE conrelid = 'public.blockchain_records'::regclass
      AND conname = 'blockchain_records_snapshot_json_check'
  ) THEN
    ALTER TABLE public.blockchain_records
      ADD CONSTRAINT blockchain_records_snapshot_json_check
      CHECK (snapshot_json IS NOT NULL);
  END IF;
END $$;

ALTER TABLE public.blockchain_records
  ALTER COLUMN snapshot_json SET NOT NULL;

-- Worker claim/retry and confirmation lookups.
CREATE INDEX IF NOT EXISTS idx_blockchain_outbox_claim
  ON public.blockchain_outbox (status, available_at, created_at);

CREATE INDEX IF NOT EXISTS idx_blockchain_anchors_status
  ON public.blockchain_anchors (status, created_at);

CREATE INDEX IF NOT EXISTS idx_blockchain_anchors_record_created
  ON public.blockchain_anchors (blockchain_record_id, created_at DESC);

-- RLS stays enabled with no anon/authenticated policies: blockchain proof tables
-- are written only by the trusted backend/worker using the database service role.
-- Public verification reads an allowlisted projection through the backend API.
