import React, { useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { ArrowLeft, Scale, CheckCircle, XCircle, Ban } from 'lucide-react'
import {
  useHarvestSession, submitHarvestFinalWeight, confirmHarvestSession,
  rejectHarvestSession, cancelHarvestSession,
} from '@/hooks/useData'
import * as apiClient from '@/lib/apiClient'
import {
  Card, CardHeader, CardTitle, Badge, Button, Input, Skeleton,
  EmptyState, ErrorBanner, PageHeader,
} from '@/components/ui'
import { useToast } from '@/components/notifications/toast-context'
import { formatDateTime, formatOrDash, timeAgo } from '@/lib/utils'

function kg(value: number | null | undefined): string {
  return formatOrDash(value, (v: number) => `${v.toFixed(2)} kg`)
}

export default function HarvestSessionPage() {
  const { sessionId } = useParams<{ sessionId: string }>()
  const navigate = useNavigate()
  const toast = useToast()
  const { data, loading, error, reload } = useHarvestSession(sessionId)
  const [finalWeight, setFinalWeight] = useState('')
  const [quantity, setQuantity] = useState('')
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [result, setResult] = useState<{ harvest_id: string; batch_id: string } | null>(null)

  const session = data?.session ?? null
  const events = data?.events ?? []

  const run = async (action: () => Promise<unknown>, onSuccess: (value: unknown) => void) => {
    setBusy(true)
    setActionError(null)
    try {
      onSuccess(await action())
      reload()
    } catch (err) {
      const message = apiClient.errorMessage(err)
      setActionError(message)
      toast.error('Harvest action failed', message)
    } finally {
      setBusy(false)
    }
  }

  if (loading) {
    return (
      <div className="space-y-6">
        <Skeleton className="h-24" />
        <Skeleton className="h-64" />
      </div>
    )
  }

  if (!session || !sessionId) {
    return (
      <div className="space-y-4">
        {error && <ErrorBanner message={error} />}
        <EmptyState
          title="Harvest session not available"
          description="This session does not exist or is not owned by your account."
        />
      </div>
    )
  }

  const awaitFinalWeight = session.status === 'started' || session.status === 'weight_detected'
  const awaitConfirmation = session.status === 'awaiting_confirmation'
  const quantityValue = quantity.trim() === ''
    ? (session.estimated_harvest_kg ?? null)
    : Number(quantity)
  const quantityValid = quantityValue !== null && Number.isFinite(quantityValue) && quantityValue > 0

  return (
    <div className="space-y-6">
      <button
        onClick={() => navigate('/hives/' + session.hive_id)}
        className="flex items-center gap-2 text-sm text-gray-500 hover:text-honey-600 transition-colors"
      >
        <ArrowLeft size={16} /> Back to hive
      </button>

      <PageHeader
        title="Harvest Session"
        description={`Started ${formatDateTime(session.started_at)} · ${timeAgo(session.started_at)}`}
        badge={<Badge variant={session.status === 'confirmed' ? 'healthy' : session.status === 'rejected' || session.status === 'cancelled' ? 'inactive' : 'warning'} className="capitalize">{session.status.replace(/_/g, ' ')}</Badge>}
      />

      {error && <ErrorBanner message={error} />}
      {actionError && <ErrorBanner message={actionError} />}

      <Card>
        <CardHeader>
          <CardTitle>Weight Evidence</CardTitle>
          <Scale size={18} className="text-honey-500" />
        </CardHeader>
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-sm">
          <div className="bg-gray-50 rounded-xl p-3">
            <div className="text-xs text-gray-400">Starting hive weight</div>
            <div className="font-semibold text-gray-800">{kg(session.initial_weight_kg)}</div>
          </div>
          <div className="bg-gray-50 rounded-xl p-3">
            <div className="text-xs text-gray-400">Smoothed weight</div>
            <div className="font-semibold text-gray-800">{kg(session.smoothed_weight_kg)}</div>
          </div>
          <div className="bg-gray-50 rounded-xl p-3">
            <div className="text-xs text-gray-400">Goal baseline / target</div>
            <div className="font-semibold text-gray-800">{kg(session.baseline_kg)} / {kg(session.target_kg)}</div>
          </div>
          <div className="bg-gray-50 rounded-xl p-3">
            <div className="text-xs text-gray-400">Estimated accumulation</div>
            <div className="font-semibold text-gray-800">{kg(session.estimated_increase_kg)}</div>
          </div>
        </div>
        <p className="mt-3 text-xs text-gray-400">
          Sensor values are advisory. The batch quantity comes only from the farmer-confirmed amount below.
        </p>
      </Card>

      {result && (
        <Card className="border-sage-200 bg-sage-50">
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-sage-700">
              <CheckCircle size={18} /> Harvest confirmed
            </CardTitle>
          </CardHeader>
          <p className="text-sm text-sage-800">Exactly one harvest and one honey batch were created.</p>
          <div className="flex flex-wrap gap-2 mt-3">
            <Button size="sm" variant="secondary" onClick={() => navigate(`/batches/${result.batch_id}`)}>View batch</Button>
          </div>
        </Card>
      )}

      {awaitFinalWeight && (
        <Card>
          <CardHeader>
            <CardTitle>Step 1 — Record weight after extraction</CardTitle>
          </CardHeader>
          <p className="text-sm text-gray-500 mb-4">
            Enter the hive weight measured after collecting honey. The system checks for a positive reduction.
          </p>
          <div className="flex flex-col sm:flex-row gap-3 items-start">
            <label className="text-xs text-gray-500 w-full sm:max-w-xs">
              Final hive weight (kg)
              <Input
                type="number"
                min="0"
                step="any"
                value={finalWeight}
                onChange={event => setFinalWeight(event.target.value)}
                placeholder="e.g. 25.0"
                aria-label="Final hive weight in kilograms"
              />
            </label>
            <Button
              className="sm:mt-5"
              disabled={busy || finalWeight.trim() === ''}
              onClick={() => void run(
                () => submitHarvestFinalWeight(sessionId, Number(finalWeight)),
                () => {
                  setActionError(null)
                  toast.success('Final weight recorded', 'The sensor-based harvest estimate has been updated.')
                },
              )}
            >
              Calculate estimate
            </Button>
          </div>
          {session.estimated_harvest_kg !== null && (
            <p className="mt-3 text-sm text-honey-700">Sensor-estimated harvest: {kg(session.estimated_harvest_kg)}</p>
          )}
        </Card>
      )}

      {awaitConfirmation && (
        <Card>
          <CardHeader>
            <CardTitle>Step 2 — Confirm actual harvest</CardTitle>
          </CardHeader>
          <p className="text-sm text-gray-500 mb-4">
            Enter the honey quantity you actually collected. You can correct the sensor estimate; a reason is required when you change it.
          </p>
          <div className="grid gap-3 sm:grid-cols-2">
            <label className="text-xs text-gray-500">
              Actual honey collected (kg)
              <Input
                type="number"
                min="0.001"
                step="any"
                value={quantity}
                placeholder={session.estimated_harvest_kg != null ? String(session.estimated_harvest_kg) : 'e.g. 4.5'}
                onChange={event => setQuantity(event.target.value)}
                aria-label="Actual honey collected in kilograms"
              />
            </label>
            <label className="text-xs text-gray-500">
              Correction reason (if changed)
              <Input
                value={reason}
                onChange={event => setReason(event.target.value)}
                placeholder="e.g. weighed at extraction"
                aria-label="Correction reason"
              />
            </label>
          </div>
          <div className="flex flex-wrap gap-2 mt-4">
            <Button
              disabled={busy || !quantityValid}
              onClick={() => void run(
                () => confirmHarvestSession(
                  sessionId,
                  quantityValue as number,
                  reason.trim() || null,
                ),
                value => {
                  setResult(value as { harvest_id: string; batch_id: string })
                  toast.success('Harvest confirmed', 'Exactly one harvest and one traceable honey batch were created.')
                },
              )}
            >
              <CheckCircle size={14} /> Confirm harvest & create batch
            </Button>
            <Button
              variant="secondary"
              disabled={busy}
              onClick={() => void run(
                () => rejectHarvestSession(sessionId, reason.trim() || 'Farmer rejected the proposal'),
                () => {
                  setNotice('Harvest proposal rejected.')
                  toast.info('Harvest proposal rejected', 'No harvest or batch was created.')
                },
              )}
            >
              <XCircle size={14} /> Reject
            </Button>
            <Button
              variant="ghost"
              disabled={busy}
              onClick={() => void run(
                () => cancelHarvestSession(sessionId, reason.trim() || 'Cancelled by farmer'),
                () => {
                  setNotice('Harvest session cancelled.')
                  toast.info('Harvest session cancelled', 'No harvest or batch was created.')
                },
              )}
            >
              <Ban size={14} /> Cancel session
            </Button>
          </div>
          <p className="mt-3 text-[11px] text-gray-400">
            Confirming creates one harvest and one traceable batch in a single database transaction.
          </p>
        </Card>
      )}

      {notice && <p className="text-sm font-medium text-sage-700">{notice}</p>}

      <Card>
        <CardHeader><CardTitle>Session History</CardTitle></CardHeader>
        {events.length === 0 ? (
          <p className="text-sm text-gray-400">No session events recorded yet.</p>
        ) : (
          <div className="space-y-2">
            {events.map((event, index) => (
              <div key={`${event.event_type}-${index}`} className="flex items-center justify-between rounded-xl bg-gray-50 p-3 text-sm">
                <span className="font-medium text-gray-700">{event.event_type.replace(/_/g, ' ')}</span>
                <span className="text-xs text-gray-400">{formatDateTime(event.occurred_at)}</span>
              </div>
            ))}
          </div>
        )}
      </Card>
    </div>
  )
}
