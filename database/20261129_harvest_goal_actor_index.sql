-- Honey Chain — cover the audit actor foreign key on harvest goal events
-- Migration name: honeychain_harvest_goal_actor_index
--
-- Additive only. goal_id is already covered by the unique threshold key and
-- hive_id by hive_harvest_goal_events_hive_notified_idx; actor_id had no
-- covering index. No RLS, grant, or data changes are made here.

CREATE INDEX IF NOT EXISTS hive_harvest_goal_events_actor_id_idx
  ON public.hive_harvest_goal_events (actor_id);
