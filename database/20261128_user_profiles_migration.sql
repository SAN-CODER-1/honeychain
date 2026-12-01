-- Honey Chain — user profile table and sample-seed idempotency indexes
-- Applied to Supabase on 2026-11-28 via Supabase MCP apply_migration.
-- Migration names:
--   honeychain_user_profiles
--   honeychain_profile_immutable_fields
--   honeychain_profile_immutable_fields_fix
--   honeychain_sample_seed_idempotency_indexes
--   honeychain_sample_seed_more_indexes
--   honeychain_sample_batch_idempotency_indexes

CREATE TABLE IF NOT EXISTS public.profiles (
  id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  email text NOT NULL,
  full_name text,
  phone text,
  avatar_url text,
  role text NOT NULL DEFAULT 'beekeeper' CHECK (role IN ('admin', 'beekeeper', 'consumer')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS profiles_email_lower_key ON public.profiles (lower(email));

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.profiles FROM anon;
GRANT SELECT, INSERT, UPDATE ON public.profiles TO authenticated;

DROP POLICY IF EXISTS "profiles_select_own" ON public.profiles;
CREATE POLICY "profiles_select_own" ON public.profiles
  FOR SELECT TO authenticated USING (auth.uid() = id);

DROP POLICY IF EXISTS "profiles_insert_own" ON public.profiles;
CREATE POLICY "profiles_insert_own" ON public.profiles
  FOR INSERT TO authenticated WITH CHECK (auth.uid() = id);

DROP POLICY IF EXISTS "profiles_update_own" ON public.profiles;
CREATE POLICY "profiles_update_own" ON public.profiles
  FOR UPDATE TO authenticated USING (auth.uid() = id) WITH CHECK (auth.uid() = id);

CREATE OR REPLACE FUNCTION public.handle_new_user_profile()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $fn$
BEGIN
  INSERT INTO public.profiles (id, email, full_name, role)
  VALUES (
    NEW.id,
    NEW.email,
    NULLIF(NEW.raw_user_meta_data ->> 'full_name', ''),
    CASE
      WHEN NEW.raw_user_meta_data ->> 'role' IN ('admin', 'beekeeper', 'consumer')
        THEN NEW.raw_user_meta_data ->> 'role'
      ELSE 'beekeeper'
    END
  )
  ON CONFLICT (id) DO NOTHING;
  RETURN NEW;
END;
$fn$;

REVOKE ALL ON FUNCTION public.handle_new_user_profile() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS on_auth_user_created_profile ON auth.users;
CREATE TRIGGER on_auth_user_created_profile
  AFTER INSERT ON auth.users
  FOR EACH ROW EXECUTE FUNCTION public.handle_new_user_profile();

CREATE OR REPLACE FUNCTION public.set_profile_updated_at()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $fn$
BEGIN
  NEW.updated_at = now();
  RETURN NEW;
END;
$fn$;

DROP TRIGGER IF EXISTS profiles_set_updated_at ON public.profiles;
CREATE TRIGGER profiles_set_updated_at
  BEFORE UPDATE ON public.profiles
  FOR EACH ROW EXECUTE FUNCTION public.set_profile_updated_at();

-- RLS alone lets a client set role/email on an owned row. Privileged server
-- writes (postgres/service_role) are allowed; browser-authenticated writes are not.
CREATE OR REPLACE FUNCTION public.enforce_profile_immutable_fields()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $fn$
DECLARE
  v_jwt_role text := current_setting('request.jwt.claim.role', true);
BEGIN
  -- Direct server/auth-trigger writes have no PostgREST JWT role. Service role
  -- is a trusted server writer. Browser-authenticated writes are guarded below.
  IF v_jwt_role IS NULL OR v_jwt_role = '' OR v_jwt_role = 'service_role' THEN
    RETURN NEW;
  END IF;

  IF TG_OP = 'INSERT' THEN
    NEW.role := 'beekeeper';
    NEW.email := COALESCE(NULLIF(current_setting('request.jwt.claim.email', true), ''), NEW.email);
    RETURN NEW;
  END IF;

  IF NEW.id IS DISTINCT FROM OLD.id
     OR NEW.email IS DISTINCT FROM OLD.email
     OR NEW.role IS DISTINCT FROM OLD.role THEN
    RAISE EXCEPTION 'id, email and role are read-only'
      USING ERRCODE = '42501';
  END IF;
  RETURN NEW;
END;
$fn$;

REVOKE ALL ON FUNCTION public.enforce_profile_immutable_fields() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS profiles_enforce_immutable_fields ON public.profiles;
CREATE TRIGGER profiles_enforce_immutable_fields
  BEFORE INSERT OR UPDATE ON public.profiles
  FOR EACH ROW EXECUTE FUNCTION public.enforce_profile_immutable_fields();

INSERT INTO public.profiles (id, email, full_name, role)
SELECT u.id, u.email, NULLIF(u.raw_user_meta_data ->> 'full_name', ''), 'beekeeper'
FROM auth.users u
ON CONFLICT (id) DO NOTHING;

-- Idempotency indexes used by the labelled sample-data seed below.
CREATE UNIQUE INDEX IF NOT EXISTS sensor_10min_aggregates_unique_window
  ON public.sensor_10min_aggregates (hive_id, device_id, window_start);
CREATE UNIQUE INDEX IF NOT EXISTS hive_openings_unique_event
  ON public.hive_openings (hive_id, opened_at, opening_type);
CREATE UNIQUE INDEX IF NOT EXISTS device_health_unique_sample
  ON public.device_health (device_id, recorded_at);
CREATE UNIQUE INDEX IF NOT EXISTS hive_events_unique_sample
  ON public.hive_events (hive_id, occurred_at, event_type);
CREATE UNIQUE INDEX IF NOT EXISTS ai_observations_unique_sample
  ON public.ai_observations (hive_id, observed_at, observation_type);
CREATE UNIQUE INDEX IF NOT EXISTS batch_events_unique_sample
  ON public.batch_events (batch_id, occurred_at, event_type);
CREATE UNIQUE INDEX IF NOT EXISTS batch_quality_screenings_unique_screen
  ON public.batch_quality_screenings (batch_id, screened_at);
CREATE UNIQUE INDEX IF NOT EXISTS quality_tests_unique_test
  ON public.quality_tests (batch_id, tested_at);
CREATE UNIQUE INDEX IF NOT EXISTS processing_records_unique_run
  ON public.processing_records (batch_id, processed_at);
CREATE UNIQUE INDEX IF NOT EXISTS blockchain_records_unique_batch
  ON public.blockchain_records (batch_id);
