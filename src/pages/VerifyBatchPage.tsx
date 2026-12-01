import { Link, useParams } from 'react-router-dom'
import {
  Calendar, CircleAlert, Hexagon, MapPin, Package, Scale, ShieldCheck,
} from 'lucide-react'
import { usePublicVerification } from '@/hooks/useData'
import {
  Badge, Card, ErrorBanner, SampleDataBadge, Skeleton,
} from '@/components/ui'
import { formatDate, formatDateTime, formatOrDash, formatWeight } from '@/lib/utils'

function statusLabel(value?: string | null, fallback = 'Pending'): string {
  if (!value) return fallback
  return value.replace(/_/g, ' ').replace(/\b\w/g, character => character.toUpperCase())
}

export default function VerifyBatchPage() {
  const { batchCode } = useParams<{ batchCode: string }>()
  const { data: verification, loading, error } = usePublicVerification(batchCode)

  if (loading) {
    return (
      <main className="min-h-screen bg-honey-50 p-6">
        <div className="max-w-xl mx-auto space-y-4">
          <Skeleton className="h-20" />
          <Skeleton className="h-72" />
        </div>
      </main>
    )
  }

  if (error || !verification) {
    return (
      <main className="min-h-screen bg-honey-50 flex items-center justify-center p-6">
        <Card className="max-w-md w-full text-center">
          <CircleAlert size={42} className="mx-auto mb-4 text-amber-500" />
          {error && <ErrorBanner message={error} />}
          <h1 className="font-display text-2xl font-bold text-gray-900">Verification unavailable</h1>
          <p className="mt-2 text-sm text-gray-500">
            This verification link is invalid or the batch is not published for public viewing.
          </p>
          <Link to="/" className="inline-block mt-6 text-sm font-semibold text-honey-700 hover:text-honey-800">
            Visit HoneyChain
          </Link>
        </Card>
      </main>
    )
  }

  const events = verification.events ?? []
  const chainStatus = (verification.blockchain_status ?? '').toLowerCase()
  const notAnchored = !chainStatus || chainStatus === 'not_anchored'
  const anchored = chainStatus === 'verified' || chainStatus === 'confirmed'
  const pending = !anchored

  return (
    <main className="min-h-screen bg-honey-50 py-10 px-4 sm:px-6">
      <div className="max-w-xl mx-auto">
        <header className="text-center mb-6">
          <div className="w-12 h-12 mx-auto mb-3 rounded-2xl bg-honey-gradient flex items-center justify-center text-2xl shadow-honey">🍯</div>
          <p className="text-sm font-semibold text-honey-700">HONEYCHAIN</p>
          <h1 className="font-display text-3xl font-bold text-gray-900 mt-1">Batch verification</h1>
        </header>

        <Card className="space-y-6">
          <div className={`rounded-xl p-4 flex items-start gap-3 ${pending ? 'bg-amber-50 border border-amber-200' : 'bg-sage-50 border border-sage-200'}`}>
            {pending
              ? <CircleAlert className="shrink-0 text-amber-600" size={24} />
              : <ShieldCheck className="shrink-0 text-sage-600" size={24} />}
            <div>
              <p className={`font-bold ${pending ? 'text-amber-800' : 'text-sage-800'}`}>
                {notAnchored ? 'Not anchored' : pending ? 'Verification pending' : 'Blockchain record anchored'}
              </p>
              <p className={`text-sm mt-1 ${pending ? 'text-amber-700' : 'text-sage-700'}`}>
                {notAnchored
                  ? 'No blockchain proof is available for this batch. Verification is pending.'
                  : pending
                    ? 'The blockchain record is not yet verified. Verification is pending.'
                    : 'A blockchain record is present for this batch.'}
              </p>
            </div>
          </div>

          <section>
            <div className="flex items-center gap-2">
              <p className="text-xs font-semibold tracking-wide text-gray-400">BATCH</p>
              {verification.is_sample && <SampleDataBadge />}
            </div>
            <h2 className="font-display font-bold text-2xl text-gray-900 mt-1">{verification.batch_code}</h2>
            <p className="mt-1 text-xs text-gray-400">Public ID: {verification.public_id}</p>
            <div className="mt-2"><Badge variant="default">{statusLabel(verification.status)}</Badge></div>
          </section>

          <div className="grid grid-cols-2 gap-4 text-sm">
            <div className="rounded-xl bg-gray-50 p-3">
              <p className="text-gray-400 text-xs flex items-center gap-1"><Calendar size={12} /> Harvest date</p>
              <p className="font-semibold text-gray-800 mt-1">{verification.harvest_date ? formatDate(verification.harvest_date) : '—'}</p>
            </div>
            <div className="rounded-xl bg-gray-50 p-3">
              <p className="text-gray-400 text-xs flex items-center gap-1"><Scale size={12} /> Quantity</p>
              <p className="font-semibold text-gray-800 mt-1">{formatOrDash(verification.quantity_kg, formatWeight)}</p>
            </div>
            <div className="rounded-xl bg-gray-50 p-3">
              <p className="text-gray-400 text-xs flex items-center gap-1"><Package size={12} /> Apiary</p>
              <p className="font-semibold text-gray-800 mt-1">{verification.origin?.apiary_name ?? '—'}</p>
            </div>
            <div className="rounded-xl bg-gray-50 p-3">
              <p className="text-gray-400 text-xs flex items-center gap-1"><Hexagon size={12} /> Hive</p>
              <p className="font-semibold text-gray-800 mt-1">{verification.origin?.hive_code ?? '—'}</p>
            </div>
            <div className="rounded-xl bg-gray-50 p-3 col-span-2">
              <p className="text-gray-400 text-xs flex items-center gap-1"><MapPin size={12} /> Location</p>
              <p className="font-semibold text-gray-800 mt-1">{verification.origin?.location ?? '—'}</p>
            </div>
          </div>

          <section className="border-t border-gray-100 pt-5">
            <p className="text-xs font-semibold tracking-wide text-gray-400">TRACEABILITY EVENTS</p>
            {events.length === 0 ? (
              <p className="mt-2 text-sm text-gray-400">No public traceability events have been recorded.</p>
            ) : (
              <div className="mt-3 space-y-2">
                {events.map((event, index) => (
                  <div key={index} className="rounded-xl bg-gray-50 p-3 text-sm">
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-semibold text-gray-800">{statusLabel(event.event_type, 'Event')}</span>
                      <span className="text-xs text-gray-400">{event.occurred_at ? formatDateTime(event.occurred_at) : '—'}</span>
                    </div>
                    <p className="mt-1 text-xs text-gray-600">{event.description}</p>
                  </div>
                ))}
              </div>
            )}
          </section>

          <div className="flex items-center gap-2 border-t border-gray-100 pt-5 text-sm">
            <ShieldCheck className="text-sky-600 shrink-0" size={18} />
            <span className="text-gray-500">Blockchain status:</span>
            <span className="font-semibold text-gray-800">{notAnchored ? 'Not anchored' : statusLabel(verification.blockchain_status)}</span>
          </div>

          <p className="text-xs text-gray-400">
            Only approved public batch fields are shown here. This page does not expose private apiary, device, or producer records.
          </p>
        </Card>

        <p className="text-center text-xs text-gray-400 mt-5">
          A QR code alone is not proof of authenticity or blockchain verification.
        </p>
        <div className="text-center mt-4">
          <Link to="/" className="text-sm font-semibold text-honey-700 hover:text-honey-800">Visit HoneyChain</Link>
        </div>
      </div>
    </main>
  )
}
