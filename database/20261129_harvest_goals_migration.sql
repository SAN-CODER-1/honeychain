-- Honey Chain — harvest goals, threshold notifications, and goal-linked sessions
-- Migration name: honeychain_harvest_goals
--
-- Additive only. The existing harvest-session -> harvest -> batch SQL functions
-- are unchanged. A goal estimates honey accumulation from smoothed hive weight;
-- the farmer's confirmed quantity remains the only source of a real harvest.
--
-- Weight aggregation is intentionally NOT duplicated here: the existing
-- public.sensor_10min_aggregates table (with raw sensor_readings fallback) is
-- the authoritative smoothed-weight source.
--
-- Security: these private beekeeper tables are enabled for RLS and are not
-- granted to anon/authenticated Data API roles. The Spring Boot service is the
-- only application reader/writer and enforces hive ownership from the JWT.

CREATE TABLE IF NOT EXISTS public.hive_harvest_goals (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  hive_id uuid NOT NULL REFERENCES public.hives(id) ON DELETE CASCADE,
  target_kg numeric(10,3) NOT NULL CHECK (target_kg > 0),
  baseline_kg numeric(10,3) NOT NULL CHECK (baseline_kg >= 0),
  baseline_recorded_at timestamptz NOT NULL DEFAULT now(),
  status text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'completed', 'cancelled')),
  created_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
  completed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT hive_harvest_goals_completed_at_check
    CHECK ((status = 'completed' AND completed_at IS NOT NULL)
           OR (status <> 'completed' AND completed_at IS NULL))
);

-- A hive can have at most one active goal; completed/cancelled goals are history.
CREATE UNIQUE INDEX IF NOT EXISTS hive_harvest_goals_one_active_per_hive
  ON public.hive_harvest_goals (hive_id) WHERE status = 'active';
CREATE INDEX IF NOT EXISTS hive_harvest_goals_hive_status_idx
  ON public.hive_harvest_goals (hive_id, status);
CREATE INDEX IF NOT EXISTS hive_harvest_goals_created_by_idx
  ON public.hive_harvest_goals (created_by);

CREATE TABLE IF NOT EXISTS public.hive_harvest_goal_events (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  goal_id uuid NOT NULL REFERENCES public.hive_harvest_goals(id) ON DELETE CASCADE,
  hive_id uuid NOT NULL REFERENCES public.hives(id) ON DELETE CASCADE,
  threshold_percent integer NOT NULL CHECK (threshold_percent IN (95, 100)),
  progress_percent numeric(7,2) NOT NULL CHECK (progress_percent >= 0),
  estimated_increase_kg numeric(10,3) NOT NULL CHECK (estimated_increase_kg >= 0),
  smoothed_weight_kg numeric(10,3) NOT NULL CHECK (smoothed_weight_kg >= 0),
  actor_id uuid REFERENCES auth.users(id) ON DELETE SET NULL,
  notified_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT hive_harvest_goal_events_threshold_key UNIQUE (goal_id, threshold_percent)
);

CREATE INDEX IF NOT EXISTS hive_harvest_goal_events_hive_notified_idx
  ON public.hive_harvest_goal_events (hive_id, notified_at DESC);

-- Provenance on the existing session. No existing column is renamed or dropped.
ALTER TABLE public.harvest_sessions
  ADD COLUMN IF NOT EXISTS goal_id uuid REFERENCES public.hive_harvest_goals(id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS baseline_kg numeric(10,3),
  ADD COLUMN IF NOT EXISTS smoothed_weight_kg numeric(10,3),
  ADD COLUMN IF NOT EXISTS estimated_increase_kg numeric(10,3),
  ADD COLUMN IF NOT EXISTS target_kg numeric(10,3);

CREATE INDEX IF NOT EXISTS harvest_sessions_goal_id_idx
  ON public.harvest_sessions (goal_id);

ALTER TABLE public.hive_harvest_goals ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.hive_harvest_goal_events ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.hive_harvest_goals FROM anon, authenticated;
REVOKE ALL ON public.hive_harvest_goal_events FROM anon, authenticated;
