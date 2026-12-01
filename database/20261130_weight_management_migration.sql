-- Honey Chain -- hive weight management, capacity validation and harvest adjustment audit
-- Additive only. Existing tables/columns are not renamed or dropped.

ALTER TABLE public.hives
    ADD COLUMN IF NOT EXISTS max_capacity_kg numeric(10,3)
        CHECK (max_capacity_kg IS NULL OR max_capacity_kg > 0),
    ADD COLUMN IF NOT EXISTS current_weight_kg numeric(10,3)
        CHECK (current_weight_kg IS NULL OR current_weight_kg >= 0),
    ADD COLUMN IF NOT EXISTS baseline_weight_kg numeric(10,3)
        CHECK (baseline_weight_kg IS NULL OR baseline_weight_kg >= 0),
    ADD COLUMN IF NOT EXISTS harvested_weight_kg numeric(10,3) NOT NULL DEFAULT 0
        CHECK (harvested_weight_kg >= 0),
    ADD COLUMN IF NOT EXISTS weight_updated_at timestamptz,
    ADD COLUMN IF NOT EXISTS weight_source text
        CHECK (weight_source IS NULL OR weight_source IN (
            'sensor', 'harvest_adjustment', 'manual_reconciliation', 'goal_reset'
        ));

CREATE INDEX IF NOT EXISTS idx_hives_max_capacity
    ON public.hives (max_capacity_kg)
    WHERE max_capacity_kg IS NOT NULL;

-- Auditable hive weight adjustments (harvests, recalibrations, reconciliations).
CREATE TABLE IF NOT EXISTS public.hive_weight_adjustments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    hive_id uuid NOT NULL REFERENCES public.hives(id) ON DELETE CASCADE,
    adjustment_type text NOT NULL CHECK (adjustment_type IN (
        'harvest', 'recalibration', 'reconciliation', 'goal_reset', 'invalid_reading_flag'
    )),
    previous_weight_kg numeric(10,3),
    new_weight_kg numeric(10,3) NOT NULL CHECK (new_weight_kg >= 0),
    delta_kg numeric(10,3),
    reason text,
    actor_id uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    harvest_session_id uuid REFERENCES public.harvest_sessions(id) ON DELETE SET NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb
);

CREATE INDEX IF NOT EXISTS idx_hive_weight_adjustments_hive_recorded
    ON public.hive_weight_adjustments (hive_id, recorded_at DESC);

ALTER TABLE public.hive_weight_adjustments ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.hive_weight_adjustments FROM anon, authenticated;
GRANT ALL ON public.hive_weight_adjustments TO service_role, postgres;

-- Keep a running total of harvested weight per hive in sync with confirmed harvests.
CREATE OR REPLACE FUNCTION public.recalculate_hive_harvested_weight(p_hive_id uuid)
RETURNS void
LANGUAGE plpgsql
AS $fn$
BEGIN
    UPDATE public.hives
    SET harvested_weight_kg = COALESCE((
            SELECT SUM(quantity_kg) FROM public.harvests WHERE hive_id = p_hive_id
        ), 0),
        updated_at = now()
    WHERE id = p_hive_id;
END;
$fn$;
