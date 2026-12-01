-- Honey Chain — ESP32 connection and provisioning schema
-- Applied to Supabase on 2026-11-29 via Supabase MCP apply_migration.
-- Migration name: honeychain_device_provisioning
--
-- Additive only. Existing devices keep provisioning_status = 'active' so the
-- current telemetry path continues to work unchanged.
--
-- Security rules:
--   * No raw activation secret, activation code, setup token, or device token
--     is ever stored. Only lowercase hex SHA-256 hashes are persisted.
--   * Factory registry is the trust anchor. A device cannot bootstrap without
--     a pre-provisioned identity and its one-time activation secret.
--   * Tables are not exposed to anon/authenticated Data API roles. The Spring
--     Boot server is the only application writer/reader of these tables.

-- ── devices: lifecycle columns ──────────────────────────────────────────────
ALTER TABLE public.devices
    ADD COLUMN IF NOT EXISTS provisioning_status text NOT NULL DEFAULT 'active',
    ADD COLUMN IF NOT EXISTS claimed_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS claimed_at timestamptz,
    ADD COLUMN IF NOT EXISTS activated_at timestamptz,
    ADD COLUMN IF NOT EXISTS pending_rotation boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS token_rotated_at timestamptz,
    ADD COLUMN IF NOT EXISTS token_revoked_at timestamptz;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'devices_provisioning_status_check'
          AND conrelid = 'public.devices'::regclass
    ) THEN
        ALTER TABLE public.devices
            ADD CONSTRAINT devices_provisioning_status_check
            CHECK (provisioning_status IN (
                'discovered', 'claimed', 'assigned', 'provisioned',
                'active', 'revoked'
            ));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_devices_provisioning_status
    ON public.devices (provisioning_status);
CREATE INDEX IF NOT EXISTS idx_devices_claimed_by
    ON public.devices (claimed_by);

-- ── factory trust anchor ────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS public.device_factory_registry (
    device_uid            text PRIMARY KEY,
    activation_secret_hash text NOT NULL,
    model                 text NOT NULL DEFAULT 'ESP32',
    hardware_revision     text,
    status                text NOT NULL DEFAULT 'factory_new',
    registered_device_id  uuid REFERENCES public.devices(id) ON DELETE SET NULL,
    registered_at         timestamptz,
    created_at            timestamptz NOT NULL DEFAULT now(),
    updated_at            timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT device_factory_registry_uid_format
        CHECK (device_uid ~ '^[A-Z0-9][A-Z0-9-]{2,39}$'),
    CONSTRAINT device_factory_registry_secret_hash_format
        CHECK (activation_secret_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT device_factory_registry_status_check
        CHECK (status IN (
            'factory_new', 'discovered', 'claimed', 'assigned',
            'provisioned', 'active', 'revoked', 'retired'
        ))
);

CREATE INDEX IF NOT EXISTS idx_device_factory_registry_status
    ON public.device_factory_registry (status);

-- ── one-time claim/discovery sessions ───────────────────────────────────────
CREATE TABLE IF NOT EXISTS public.device_claim_sessions (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    device_uid          text NOT NULL
                        REFERENCES public.device_factory_registry(device_uid) ON DELETE CASCADE,
    status              text NOT NULL DEFAULT 'discovered',
    activation_code_hash text NOT NULL,
    setup_token_hash    text,
    code_attempts       integer NOT NULL DEFAULT 0,
    hive_id             uuid REFERENCES public.hives(id) ON DELETE SET NULL,
    device_id           uuid REFERENCES public.devices(id) ON DELETE SET NULL,
    claimed_by          uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    discovered_at       timestamptz NOT NULL DEFAULT now(),
    expires_at          timestamptz NOT NULL,
    claimed_at          timestamptz,
    token_delivered_at  timestamptz,
    activated_at        timestamptz,
    updated_at          timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT device_claim_sessions_activation_hash_format
        CHECK (activation_code_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT device_claim_sessions_setup_hash_format
        CHECK (setup_token_hash IS NULL OR setup_token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT device_claim_sessions_status_check
        CHECK (status IN (
            'discovered', 'claimed', 'assigned', 'provisioned',
            'active', 'expired', 'failed', 'revoked'
        )),
    CONSTRAINT device_claim_sessions_attempts_check
        CHECK (code_attempts >= 0 AND code_attempts <= 10),
    CONSTRAINT device_claim_sessions_expiry_check
        CHECK (expires_at > discovered_at)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_device_claim_session_open
    ON public.device_claim_sessions (device_uid)
    WHERE status IN ('discovered', 'claimed', 'assigned', 'provisioned');

CREATE INDEX IF NOT EXISTS idx_device_claim_sessions_status_expiry
    ON public.device_claim_sessions (status, expires_at);
CREATE INDEX IF NOT EXISTS idx_device_claim_sessions_device_id
    ON public.device_claim_sessions (device_id);

-- ── hash-only device credentials ────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS public.device_credentials (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    device_id     uuid NOT NULL REFERENCES public.devices(id) ON DELETE CASCADE,
    session_id    uuid REFERENCES public.device_claim_sessions(id) ON DELETE SET NULL,
    token_hash    text NOT NULL,
    status        text NOT NULL DEFAULT 'active',
    created_at    timestamptz NOT NULL DEFAULT now(),
    activated_at  timestamptz,
    revoked_at    timestamptz,
    CONSTRAINT device_credentials_token_hash_format
        CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT device_credentials_status_check
        CHECK (status IN ('active', 'pending', 'revoked'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_device_credential_active
    ON public.device_credentials (device_id)
    WHERE status = 'active';
CREATE UNIQUE INDEX IF NOT EXISTS uq_device_credential_pending
    ON public.device_credentials (device_id)
    WHERE status = 'pending';
CREATE INDEX IF NOT EXISTS idx_device_credentials_status
    ON public.device_credentials (status);

-- ── updated_at triggers ─────────────────────────────────────────────────────
DROP TRIGGER IF EXISTS trg_device_factory_registry_updated_at
    ON public.device_factory_registry;
CREATE TRIGGER trg_device_factory_registry_updated_at
    BEFORE UPDATE ON public.device_factory_registry
    FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

DROP TRIGGER IF EXISTS trg_device_claim_sessions_updated_at
    ON public.device_claim_sessions;
CREATE TRIGGER trg_device_claim_sessions_updated_at
    BEFORE UPDATE ON public.device_claim_sessions
    FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

-- ── Data API exposure ───────────────────────────────────────────────────────
-- RLS is enabled and no policies are created: browsers cannot read these
-- tables directly. The Spring Boot server uses privileged DB credentials and
-- enforces JWT ownership in code.
ALTER TABLE public.device_factory_registry ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.device_claim_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.device_credentials ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.device_factory_registry FROM anon, authenticated;
REVOKE ALL ON public.device_claim_sessions FROM anon, authenticated;
REVOKE ALL ON public.device_credentials FROM anon, authenticated;

GRANT ALL ON public.device_factory_registry TO service_role, postgres;
GRANT ALL ON public.device_claim_sessions TO service_role, postgres;
GRANT ALL ON public.device_credentials TO service_role, postgres;
