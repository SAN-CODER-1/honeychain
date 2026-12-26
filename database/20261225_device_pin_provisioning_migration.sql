-- Honey Chain — physical PIN device claiming
-- Additive migration: replaces backend-generated temporary activation codes with a
-- factory-printed physical PIN. Existing active/provisioned devices are unaffected.
--
-- Raw PINs are never stored. physical_pin_hash stores a slow password hash
-- (bcrypt) generated during factory provisioning. The PIN is printed on the
-- device enclosure and entered by the farmer in the dashboard.

-- ── factory registry: physical PIN and persisted attempt lockout ────────────
ALTER TABLE public.device_factory_registry
    ADD COLUMN IF NOT EXISTS physical_pin_hash text,
    ADD COLUMN IF NOT EXISTS pin_failed_attempts integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS pin_locked_until timestamptz,
    ADD COLUMN IF NOT EXISTS pin_consumed_at timestamptz;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'device_factory_registry_pin_hash_format'
          AND conrelid = 'public.device_factory_registry'::regclass
    ) THEN
        ALTER TABLE public.device_factory_registry
            ADD CONSTRAINT device_factory_registry_pin_hash_format
            CHECK (physical_pin_hash IS NULL OR char_length(physical_pin_hash) BETWEEN 20 AND 200);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'device_factory_registry_pin_attempts_check'
          AND conrelid = 'public.device_factory_registry'::regclass
    ) THEN
        ALTER TABLE public.device_factory_registry
            ADD CONSTRAINT device_factory_registry_pin_attempts_check
            CHECK (pin_failed_attempts >= 0 AND pin_failed_attempts <= 100);
    END IF;
END $$;

-- ── claim sessions: activation code is no longer required; PIN verification ──
ALTER TABLE public.device_claim_sessions
    ALTER COLUMN activation_code_hash DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS pin_verified_at timestamptz,
    ADD COLUMN IF NOT EXISTS pin_verified_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS pin_verification_expires_at timestamptz;

ALTER TABLE public.device_claim_sessions
    DROP CONSTRAINT IF EXISTS device_claim_sessions_status_check;

ALTER TABLE public.device_claim_sessions
    ADD CONSTRAINT device_claim_sessions_status_check
    CHECK (status IN (
        'discovered', 'pin_verified', 'claimed', 'assigned', 'provisioned',
        'active', 'expired', 'failed', 'revoked'
    ));

DROP INDEX IF EXISTS public.uq_device_claim_session_open;
CREATE UNIQUE INDEX uq_device_claim_session_open
    ON public.device_claim_sessions (device_uid)
    WHERE status IN ('discovered', 'pin_verified', 'claimed', 'assigned', 'provisioned');

CREATE INDEX IF NOT EXISTS idx_device_claim_sessions_pin_verified_by
    ON public.device_claim_sessions (pin_verified_by);

-- Old unclaimed activation-code sessions cannot be completed through the PIN UI.
UPDATE public.device_claim_sessions
SET status = 'expired', updated_at = now()
WHERE status = 'discovered';

-- Existing registry rows have no physical_pin_hash. Factory provisioning must set
-- one before those devices can be claimed again; already active devices keep working.
