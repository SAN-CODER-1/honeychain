import { Link, useParams } from 'react-router-dom'
import {
  Calendar, CircleAlert, ExternalLink, Hexagon, MapPin, Package, Scale, ShieldAlert, ShieldCheck,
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

function explorerBase(network?: string | null): string | null {
  const normalized = (network ?? '').toLowerCase()
  if (normalized.includes('amoy')) return 'https://amoy.polygonscan.com'
  if (normalized.includes('mainnet')) return 'https://polygonscan.com'
  return null
}

function proofLabel(status: string): string {
  switch (status) {
    case 'confirmed':
    case 'verified': return 'Blockchain verified'
    case 'submitted': return 'Transaction submitted — awaiting confirmations'
    case 'pending': return 'Anchoring queued'
    case 'mismatch': return 'Verification mismatch'
    case 'verification_failed': return 'Verification failed'
    case 'verification_unavailable': return 'On-chain verification unavailable'
    case 'failed': return 'Anchoring failed'
    default: return 'Not anchored'
  }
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
  const proof = verification.blockchain ?? null
  const chainStatus = (proof?.status ?? verification.blockchain_status ?? '').toLowerCase()
  const notAnchored = !chainStatus || chainStatus === 'not_anchored'
  const verified = chainStatus === 'confirmed' && proof?.verified === true
  const failed = chainStatus === 'failed' || chainStatus === 'mismatch' || chainStatus === 'verification_failed'
  const base = explorerBase(proof?.network)
  const txUrl = base && proof?.transaction_hash ? `${base}/tx/${proof.transaction_hash}` : null
  const contractUrl = base && proof?.contract_address ? `${base}/address/${proof.contract_address}` : null

  return (
    <main className="min-h-screen bg-honey-50 py-10 px-4 sm:px-6">
      <div className="max-w-xl mx-auto">
        <header className="text-center mb-6">
          <div className="w-12 h-12 mx-auto mb-3 rounded-2xl bg-honey-gradient flex items-center justify-center text-2xl shadow-honey">🍯</div>
          <p className="text-sm font-semibold text-honey-700">HONEYCHAIN</p>
          <h1 className="font-display text-3xl font-bold text-gray-900 mt-1">Batch verification</h1>
        </header>

        <Card className="space-y-6">
          <div className={`rounded-xl p-4 flex items-start gap-3 ${verified ? 'bg-sage-50 border border-sage-200' : failed ? 'bg-red-50 border border-red-200' : 'bg-amber-50 border border-amber-200'}`}>
            {verified
              ? <ShieldCheck className="shrink-0 text-sage-600" size={24} />
              : failed
                ? <ShieldAlert className="shrink-0 text-red-600" size={24} />
                : <CircleAlert className="shrink-0 text-amber-600" size={24} />}
            <div>
              <p className={`font-bold ${verified ? 'text-sage-800' : failed ? 'text-red-800' : 'text-amber-800'}`}>
                {proofLabel(chainStatus)}
              </p>
              <p className={`text-sm mt-1 ${verified ? 'text-sage-700' : failed ? 'text-red-700' : 'text-amber-700'}`}>
                {verified
                  ? 'The anchored on-chain fingerprint matches the stored snapshot and the current batch record.'
                  : failed
                    ? (proof?.reason ?? 'The blockchain proof could not be verified.')
                    : notAnchored
                      ? 'No blockchain proof is available for this batch.'
                      : chainStatus === 'submitted'
                        ? 'The transaction has been submitted and is waiting for on-chain confirmations.'
                        : (proof?.reason ?? 'A snapshot has been queued for blockchain anchoring.')}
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

          <section className="border-t border-gray-100 pt-5 space-y-3">
            <div className="flex items-center gap-2 text-sm">
              <ShieldCheck className="text-sky-600 shrink-0" size={18} />
              <span className="text-gray-500">Blockchain status:</span>
              <span className="font-semibold text-gray-800">{proofLabel(chainStatus)}</span>
            </div>
            {proof && (proof.data_hash || proof.transaction_hash) && (
              <dl className="grid grid-cols-1 gap-2 text-xs">
                {proof.data_hash && (
                  <div className="rounded-xl bg-gray-50 p-3">
                    <dt className="text-gray-400">Data fingerprint (SHA-256)</dt>
                    <dd className="mt-1 font-mono break-all text-gray-700">{proof.data_hash}</dd>
                  </div>
                )}
                {proof.network && (
                  <div className="rounded-xl bg-gray-50 p-3">
                    <dt className="text-gray-400">Network</dt>
                    <dd className="mt-1 font-semibold text-gray-800">{proof.network}</dd>
                  </div>
                )}
                {proof.contract_address && (
                  <div className="rounded-xl bg-gray-50 p-3">
                    <dt className="text-gray-400">Contract address</dt>
                    <dd className="mt-1 font-mono break-all text-gray-700">
                      {contractUrl
                        ? <a href={contractUrl} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-honey-700 underline">{proof.contract_address}<ExternalLink size={12} /></a>
                        : proof.contract_address}
                    </dd>
                  </div>
                )}
                {proof.transaction_hash && (
                  <div className="rounded-xl bg-gray-50 p-3">
                    <dt className="text-gray-400">Transaction hash</dt>
                    <dd className="mt-1 font-mono break-all text-gray-700">
                      {txUrl
                        ? <a href={txUrl} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-honey-700 underline">{proof.transaction_hash}<ExternalLink size={12} /></a>
                        : proof.transaction_hash}
                    </dd>
                  </div>
                )}
                {(proof.block_number != null || proof.confirmations != null) && (
                  <div className="grid grid-cols-2 gap-2">
                    <div className="rounded-xl bg-gray-50 p-3">
                      <dt className="text-gray-400">Block</dt>
                      <dd className="mt-1 font-semibold text-gray-800">{proof.block_number ?? '—'}</dd>
                    </div>
                    <div className="rounded-xl bg-gray-50 p-3">
                      <dt className="text-gray-400">Confirmations</dt>
                      <dd className="mt-1 font-semibold text-gray-800">{proof.confirmations ?? '—'}</dd>
                    </div>
                  </div>
                )}
                {proof.verified_at && (
                  <div className="rounded-xl bg-gray-50 p-3">
                    <dt className="text-gray-400">Verified at</dt>
                    <dd className="mt-1 font-semibold text-gray-800">{formatDateTime(proof.verified_at)}</dd>
                  </div>
                )}
              </dl>
            )}
          </section>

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
