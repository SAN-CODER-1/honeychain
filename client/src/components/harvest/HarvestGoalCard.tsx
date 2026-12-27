import React, { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Target, TrendingUp, BellRing, Play, Pencil, RotateCcw } from 'lucide-react'
import {
  Card, CardHeader, CardTitle, Badge, Button, Input, Skeleton,
  EmptyState, ErrorBanner, SampleDataBadge,
} from '@/components/ui'
import { useToast } from '@/components/notifications/toast-context'
import {
  useHarvestGoal, saveHarvestGoal, resetHarvestBaseline, startHarvestFromGoal,
} from '@/hooks/useData'
import * as apiClient from '@/lib/apiClient'
import type { Hive } from '@/lib/supabase'
import type { HarvestGoalProgressResponse } from '@/types/api'

function formatKg(value: number | null | undefined): string {
  if (value === null || value === undefined) return '—'
  return `${value.toFixed(1)} kg`
}

function progressWidth(value: number | null | undefined): number {
  if (value === null || value === undefined || Number.isNaN(value)) return 0
  return Math.max(0, Math.min(100, value))
}

function stateBadgeVariant(state?: string): 'healthy' | 'warning' | 'critical' | 'inactive' | 'normal' | 'default' {
  if (state === 'goal_reached') return 'healthy'
  if (state === 'harvest_preparation_recommended') return 'warning'
  if (state === 'harvest_in_progress') return 'normal'
  if (state === 'waiting_for_weight') return 'inactive'
  return 'default'
}

interface HarvestGoalCardProps {
  hive: Hive
  compact?: boolean
  refreshToken?: number
}

/** Live goal progress. All figures shown here are estimates until confirmed by the farmer. */
export default function HarvestGoalCard({ hive, compact = false, refreshToken = 0 }: HarvestGoalCardProps) {
  const navigate = useNavigate()
  const toast = useToast()
  const { data, loading, error, reload } = useHarvestGoal(hive.id, refreshToken)
  const [editing, setEditing] = useState(false)
  const [target, setTarget] = useState('10')
  const [baseline, setBaseline] = useState('')
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const goal = data?.goal ?? null
  const notifications = data?.notifications ?? []
  const origin = `${hive.apiary?.name || 'Apiary'} / ${hive.hive_code}`

  const canStart = Boolean(goal?.harvest_recommended && !goal.active_session_id && goal.smoothed_weight_kg != null)
  const progressLabel = goal?.progress_percent === null || goal?.progress_percent === undefined
    ? '—'
    : `${progressWidth(goal.progress_percent).toFixed(0)}%`
  const startHint = !goal
    ? 'Set a goal; Start becomes available when live weight reaches 95% of the target.'
    : goal.active_session_id
      ? 'Finish or cancel the open harvest session before starting another.'
      : goal.smoothed_weight_kg == null
        ? 'Waiting for a live weight reading before harvesting can start.'
        : goal.harvest_recommended
          ? 'Live weight has reached the 95% preparation threshold.'
          : `Start unlocks at 95% progress (currently ${progressLabel}).`

  const openEditor = () => {
    setTarget(goal ? String(goal.target_kg) : '10')
    setBaseline('')
    setActionError(null)
    setNotice(null)
    setEditing(true)
  }

  const runAction = async (action: () => Promise<HarvestGoalProgressResponse | void>, message: string) => {
    setBusy(true)
    setActionError(null)
    setNotice(null)
    try {
      await action()
      setNotice(message)
      toast.success('Harvest goal updated', message)
      setEditing(false)
      reload()
    } catch (err) {
      const errorText = apiClient.errorMessage(err)
      setActionError(errorText)
      toast.error('Harvest goal update failed', errorText)
    } finally {
      setBusy(false)
    }
  }

  const handleSave = () => {
    const targetKg = Number(target)
    if (!Number.isFinite(targetKg) || targetKg <= 0) {
      setActionError('Enter a target greater than zero.')
      return
    }
    const baselineValue = baseline.trim() === '' ? null : Number(baseline)
    if (baselineValue !== null && (!Number.isFinite(baselineValue) || baselineValue < 0)) {
      setActionError('Baseline must be zero or greater.')
      return
    }
    void runAction(
      () => saveHarvestGoal(hive.id, { target_kg: targetKg, baseline_kg: baselineValue }),
      'Harvest goal saved.',
    )
  }

  const handleStart = async () => {
    setBusy(true)
    setActionError(null)
    try {
      const result = await startHarvestFromGoal(hive.id)
      navigate(`/harvest-sessions/${result.session_id}`)
    } catch (err) {
      const errorText = apiClient.errorMessage(err)
      setActionError(errorText)
      toast.error('Unable to start harvest', errorText)
    } finally {
      setBusy(false)
    }
  }

  return (
    <Card className={compact ? 'p-5' : ''}>
      <CardHeader>
        <div className="flex items-center gap-2">
          <CardTitle className="text-base">Harvest Goal</CardTitle>
          <Badge variant={stateBadgeVariant(goal?.state)}>{goal?.state.replace(/_/g, ' ') ?? 'not set'}</Badge>
        </div>
        <Target size={18} className="text-honey-500" />
      </CardHeader>

      <div className="flex flex-wrap items-center gap-2 mb-3">
        <p className="text-xs font-semibold uppercase tracking-wide text-gray-400">{origin}</p>
        {hive.is_sample && <SampleDataBadge />}
      </div>

      {error && <ErrorBanner message={error} />}
      {actionError && <ErrorBanner message={actionError} />}
      {notice && <p className="mb-3 text-xs font-medium text-sage-700">{notice}</p>}

      {loading ? (
        <div className="space-y-3"><Skeleton className="h-10" /><Skeleton className="h-20" /></div>
      ) : !goal ? (
        <EmptyState
          title="No harvest goal set"
          description="Set a target for this hive to monitor estimated honey accumulation from live weight. Use Edit harvest goal below to create the first goal."
        />
      ) : (
        <>
          <div className="grid grid-cols-3 gap-3 mb-4">
            <div className="bg-honey-50 rounded-xl p-3">
              <div className="text-[11px] text-gray-400 mb-1">Net increase*</div>
              <div className="font-display font-bold text-honey-700">{formatKg(goal.estimated_increase_kg)}</div>
            </div>
            <div className="bg-sage-50 rounded-xl p-3">
              <div className="text-[11px] text-gray-400 mb-1">Target</div>
              <div className="font-display font-bold text-sage-700">{formatKg(goal.target_kg)}</div>
            </div>
            <div className="bg-sky-50 rounded-xl p-3">
              <div className="text-[11px] text-gray-400 mb-1">Progress</div>
              <div className="font-display font-bold text-sky-700">
                {goal.progress_percent === null ? '—' : `${progressWidth(goal.progress_percent).toFixed(0)}%`}
              </div>
            </div>
          </div>

          <div className="h-2 w-full rounded-full bg-gray-100 overflow-hidden mb-3" aria-label="Harvest goal progress">
            <div
              className={`h-full rounded-full ${goal.goal_reached ? 'bg-sage-500' : goal.harvest_recommended ? 'bg-amber-400' : 'bg-honey-400'}`}
              style={{ width: `${progressWidth(goal.progress_percent)}%` }}
            />
          </div>

          <p className="text-sm text-gray-600 min-h-[40px]">{goal.message}</p>
          {goal.weight_recorded_at && (
            <p className="mt-1 text-[11px] text-gray-400">
              Smoothed {formatKg(goal.smoothed_weight_kg)} · {goal.weight_sample_count ?? 0} samples · {goal.weight_source ?? 'unknown source'}
            </p>
          )}

          {notifications.length > 0 && (
            <div className="flex flex-wrap gap-2 mt-3">
              {notifications.map(event => (
                <Badge key={event.threshold_percent} variant={event.threshold_percent === 100 ? 'healthy' : 'warning'}>
                  <BellRing size={12} /> {event.threshold_percent}% · {event.progress_percent.toFixed(0)}%
                </Badge>
              ))}
            </div>
          )}

          <p className="mt-3 text-[11px] leading-relaxed text-gray-400">
            *Estimate = smoothed hive weight − baseline. ESP32 load cells measure total hive weight,
            not pure honey. Only the farmer-confirmed quantity creates a harvest and batch.
          </p>
        </>
      )}

      {editing && (
        <div className="mt-4 grid gap-3 sm:grid-cols-2">
          <label className="text-xs text-gray-500">
            Target (kg)
            <Input
              type="number"
              min="0.001"
              step="any"
              value={target}
              onChange={event => setTarget(event.target.value)}
              aria-label="Harvest target in kilograms"
            />
          </label>
          <label className="text-xs text-gray-500">
            Baseline (kg, optional)
            <Input
              type="number"
              min="0"
              step="any"
              value={baseline}
              placeholder="Use latest smoothed weight"
              onChange={event => setBaseline(event.target.value)}
              aria-label="Harvest baseline in kilograms"
            />
          </label>
          <p className="text-[11px] leading-relaxed text-gray-400 sm:col-span-2">
            Leave baseline empty to capture the current smoothed live weight. Progress starts at 0% from that reading.
          </p>
          <div className="flex gap-2 sm:col-span-2">
            <Button size="sm" onClick={handleSave} disabled={busy}>Save goal</Button>
            <Button size="sm" variant="ghost" onClick={() => setEditing(false)} disabled={busy}>Cancel</Button>
          </div>
        </div>
      )}

      <div className="flex flex-wrap items-center gap-2 mt-4">
        {goal?.active_session_id ? (
          <Button size="sm" onClick={() => navigate(`/harvest-sessions/${goal.active_session_id}`)}>
            <Play size={14} /> Continue harvest session
          </Button>
        ) : (
          <Button size="sm" onClick={() => void handleStart()} disabled={busy || !canStart}>
            <Play size={14} /> Start harvest
          </Button>
        )}
        <Button size="sm" variant="secondary" onClick={openEditor} disabled={busy} aria-expanded={editing}>
          <Pencil size={14} /> Edit harvest goal
        </Button>
        {goal && (
          <Button
            size="sm"
            variant="ghost"
            disabled={busy}
            onClick={() => void runAction(
              () => resetHarvestBaseline(hive.id, {}),
              'Baseline reset from the latest smoothed weight.',
            )}
          >
            <RotateCcw size={14} /> Reset baseline
          </Button>
        )}
        {!canStart && (
          <span className="inline-flex items-center gap-1 text-[11px] text-gray-400">
            <TrendingUp size={12} /> {startHint}
          </span>
        )}
      </div>
    </Card>
  )
}
