import React, { useState } from 'react'
import { useParams, useNavigate } from 'react-router-dom'
import {
  ArrowLeft, QrCode, Scale, Calendar, Hexagon, Package, CheckCircle, Link2,
  ShieldCheck,
} from 'lucide-react'
import { QRCodeSVG } from 'qrcode.react'
import { useBatchDetail } from '@/hooks/useData'
import {
  Card, CardHeader, CardTitle, Badge, Skeleton, EmptyState,
  PageHeader, ErrorBanner, SampleDataBadge,
} from '@/components/ui'
import { formatDate, formatDateTime, formatWeight, formatOrDash, generateBatchQR } from '@/lib/utils'
import type {
  BatchBlockchainDto, BatchEventDto, BatchHarvestDto, BatchQualityDto,
} from '@/types/api'

type TabKey = 'journey' | 'harvests' | 'quality' | 'blockchain' | 'qr'

function statusLabel(value?: string | null, fallback = 'Pending'): string {
  if (!value) return fallback
  return value.replace(/_/g, ' ').replace(/\b\w/g, character => character.toUpperCase())
}

function blockchainStatusLabel(value?: string | null): string {
  const normalized = (value ?? '').toLowerCase()
  if (!normalized || normalized === 'not_anchored') return 'Not anchored'
  if (normalized === 'pending' || normalized === 'submitted') return 'Verification pending'
  return statusLabel(value)
}

function qrStatusLabel(value?: string | null): string {
  return (value ?? '').toLowerCase() === 'generated' ? 'QR available' : 'QR pending'
}

function eventIcon(eventType: string): string {
  const type = eventType.toLowerCase()
  if (type.includes('harvest')) return '🌾'
  if (type.includes('quality') || type.includes('lab')) return '🔬'
  if (type.includes('blockchain')) return '⛓️'
  if (type.includes('qr')) return '📱'
  if (type.includes('pack')) return '📦'
  if (type.includes('extract') || type.includes('process')) return '⚙️'
  return '•'
}

function renderRecordValue(value: unknown): string {
  if (value === null || value === undefined || value === '') return '—'
  if (typeof value === 'boolean') return value ? 'Yes' : 'No'
  if (typeof value === 'number' || typeof value === 'string') return String(value)
  return '—'
}

function RecordList({ records, label }: { records: Array<Record<string, unknown>>; label: string }) {
  if (records.length === 0) return null

  return (
    <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
      {records.map((record, index) => {
        const entries = Object.entries(record).filter(([key]) => key !== 'id' && key !== 'batch_id')
        return (
          <div key={index} className="rounded-xl border border-gray-200 bg-gray-50 p-4">
            <p className="text-xs font-bold uppercase tracking-wide text-gray-600">{label} {index + 1}</p>
            {entries.length === 0 ? (
              <p className="mt-2 text-xs text-gray-400">No fields recorded.</p>
            ) : (
              <dl className="mt-2 grid grid-cols-2 gap-x-3 gap-y-2 text-xs">
                {entries.map(([key, value]) => (
                  <div key={key} className="min-w-0">
                    <dt className="text-gray-400 truncate">{statusLabel(key, key)}</dt>
                    <dd className="font-medium text-gray-800 break-words">{renderRecordValue(value)}</dd>
                  </div>
                ))}
              </dl>
            )}
          </div>
        )
      })}
    </div>
  )
}

function JourneyPanel({ events }: { events: BatchEventDto[] }) {
  if (events.length === 0) return <EmptyState title="No journey events recorded" description="Traceability events will appear here when they are recorded." />

  return (
    <div className="relative">
      <div className="absolute left-5 top-5 bottom-5 w-0.5 bg-gradient-to-b from-honey-300 via-honey-200 to-honey-100" />
      <div className="space-y-4">
        {events.map((event, index) => (
          <div key={index} className="relative flex items-start gap-4 pl-12">
            <div className="absolute left-2 top-3 w-7 h-7 rounded-full flex items-center justify-center text-sm border-2 border-honey-200 bg-honey-50 z-10">
              {eventIcon(event.event_type)}
            </div>
            <div className="flex-1 border rounded-xl p-4 border-honey-100 bg-honey-50/40">
              <div className="flex flex-wrap items-center justify-between gap-2 mb-1">
                <span className="text-xs font-bold uppercase tracking-wide text-honey-700">
                  {statusLabel(event.event_type, 'Event')}
                </span>
                <span className="text-xs text-gray-400">{event.occurred_at ? formatDateTime(event.occurred_at) : '—'}</span>
              </div>
              <p className="text-sm text-gray-700">{event.description || 'No description provided.'}</p>
              {event.source && <p className="mt-1 text-xs text-gray-400">Source: {event.source}</p>}
            </div>
          </div>
        ))}
      </div>
    </div>
  )
}

function HarvestsPanel({ harvests }: { harvests: BatchHarvestDto[] }) {
  if (harvests.length === 0) return <EmptyState title="No harvest records" description="This batch has no linked harvest records available." />

  return (
    <div className="space-y-2">
      {harvests.map((harvest, index) => (
        <div key={index} className="flex flex-wrap items-center justify-between gap-2 p-3 bg-gray-50 rounded-xl text-sm">
          <div>
            <span className="font-semibold text-gray-800">{harvest.harvest_code}</span>
            <span className="text-gray-400 ml-2 text-xs">{harvest.hive_code ?? 'Unknown hive'}</span>
          </div>
          <div className="flex items-center gap-3 text-xs text-gray-600">
            <span>{harvest.harvest_date ? formatDate(harvest.harvest_date) : '—'}</span>
            <span className="font-semibold">{formatOrDash(harvest.quantity_kg, formatWeight)}</span>
          </div>
        </div>
      ))}
    </div>
  )
}

function QualityPanel({ quality }: { quality?: BatchQualityDto | null }) {
  const screenings = quality?.screenings ?? []
  const tests = quality?.tests ?? []

  if (screenings.length === 0 && tests.length === 0) {
    return <EmptyState title="No quality records" description="No screenings or lab tests have been recorded for this batch." />
  }

  return (
    <div className="space-y-6">
      {screenings.length > 0 && (
        <section className="space-y-3">
          <h4 className="text-sm font-semibold text-gray-700">Screenings</h4>
          <RecordList records={screenings} label="Screening" />
        </section>
      )}
      {tests.length > 0 && (
        <section className="space-y-3">
          <h4 className="text-sm font-semibold text-gray-700">Tests</h4>
          <RecordList records={tests} label="Test" />
        </section>
      )}
      <div className="rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs text-amber-700">
        Recorded quality data is informational and does not replace laboratory certification.
      </div>
    </div>
  )
}

function BlockchainPanel({ blockchain }: { blockchain?: BatchBlockchainDto | null }) {
  const status = (blockchain?.status ?? 'not_anchored').toLowerCase()
  const notAnchored = !blockchain || status === 'not_anchored'

  if (notAnchored) {
    return (
      <div className="rounded-xl border border-amber-200 bg-amber-50 p-5">
        <div className="flex items-center gap-3">
          <Link2 size={22} className="shrink-0 text-amber-600" />
          <div>
            <p className="font-semibold text-amber-800">Not anchored</p>
            <p className="mt-1 text-sm text-amber-700">Verification pending — no blockchain proof is available for this batch.</p>
          </div>
        </div>
      </div>
    )
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant="default">{statusLabel(blockchain?.status)}</Badge>
        <Badge variant={blockchain?.verified ? 'verified' : 'warning'}>
          {blockchain?.verified ? 'Fingerprint verified' : 'Verification pending'}
        </Badge>
      </div>
      <dl className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-sm">
        <div className="rounded-xl bg-gray-50 p-3">
          <dt className="text-xs text-gray-400">Status</dt>
          <dd className="mt-1 font-semibold text-gray-800">{statusLabel(blockchain?.status)}</dd>
        </div>
        <div className="rounded-xl bg-gray-50 p-3">
          <dt className="text-xs text-gray-400">Hash algorithm</dt>
          <dd className="mt-1 font-semibold text-gray-800">{blockchain?.hash_algorithm ?? '—'}</dd>
        </div>
        <div className="rounded-xl bg-gray-50 p-3">
          <dt className="text-xs text-gray-400">Snapshot version</dt>
          <dd className="mt-1 font-semibold text-gray-800">{blockchain?.snapshot_version ?? '—'}</dd>
        </div>
        <div className="rounded-xl bg-gray-50 p-3 col-span-full">
          <dt className="text-xs text-gray-400">Data hash</dt>
          <dd className="mt-1 font-mono text-xs text-gray-700 break-all">{blockchain?.data_hash ?? '—'}</dd>
        </div>
      </dl>
    </div>
  )
}

function QRPanel({ status, batchCode }: { status?: string | null; batchCode: string }) {
  const generated = (status ?? '').toLowerCase() === 'generated'
  const verifyUrl = generateBatchQR(batchCode)

  return (
    <div className="flex flex-col items-center gap-4 text-center py-6">
      <div className="rounded-2xl border border-honey-100 bg-white p-4 shadow-sm">
        <QRCodeSVG
          value={verifyUrl}
          size={196}
          bgColor="#ffffff"
          fgColor="#111827"
          title={`QR code for ${batchCode} public verification`}
        />
      </div>
      <div className="max-w-md">
        <p className="font-semibold text-gray-800">Public verification QR</p>
        <p className="mt-1 text-sm text-gray-500">
          Scan to open the public verification page for {batchCode}. A scannable code does not confirm blockchain verification.
        </p>
      </div>
      <a
        href={verifyUrl}
        className="text-sm font-medium text-honey-700 hover:text-honey-800 underline break-all"
      >
        {verifyUrl}
      </a>
      <div className="flex flex-wrap items-center justify-center gap-2">
        <Badge variant="default">{qrStatusLabel(status)}</Badge>
        <Badge variant="warning">{generated ? 'QR available' : 'Generated on demand'}</Badge>
      </div>
    </div>
  )
}

export default function BatchDetailPage() {
  const { batchId } = useParams<{ batchId: string }>()
  const navigate = useNavigate()
  const { data: batch, loading, error } = useBatchDetail(batchId)
  const [tab, setTab] = useState<TabKey>('journey')

  if (loading) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-32" />
        <Skeleton className="h-64" />
      </div>
    )
  }

  if (error || !batch) {
    return (
      <div className="space-y-4">
        {error && <ErrorBanner message={error} />}
        <EmptyState
          icon={<Package size={48} />}
          title="Batch unavailable"
          description="The batch could not be found or the link is invalid."
        />
      </div>
    )
  }

  const tabs: { key: TabKey; label: string; icon: React.ReactNode }[] = [
    { key: 'journey', label: 'Journey', icon: <CheckCircle size={14} /> },
    { key: 'harvests', label: 'Harvests', icon: <Scale size={14} /> },
    { key: 'quality', label: 'Quality', icon: <ShieldCheck size={14} /> },
    { key: 'blockchain', label: 'Blockchain', icon: <Link2 size={14} /> },
    { key: 'qr', label: 'QR', icon: <QrCode size={14} /> },
  ]

  return (
    <div className="space-y-6">
      <button onClick={() => navigate('/batches')} className="flex items-center gap-2 text-sm text-gray-500 hover:text-honey-600 transition-colors">
        <ArrowLeft size={16} /> Back to Batches
      </button>

      <PageHeader
        title={batch.batch_code}
        description={`Public ID ${batch.public_id} · Created ${formatDate(batch.created_at)}`}
        badge={
          <div className="flex items-center gap-2">
            {batch.is_sample && <SampleDataBadge />}
            <Badge variant={batch.blockchain_status.toLowerCase() === 'verified' ? 'verified' : 'warning'}>
              {statusLabel(batch.status)}
            </Badge>
          </div>
        }
      />

      <div className="grid grid-cols-2 sm:grid-cols-3 gap-4">
        <Card className="flex flex-col gap-2">
          <div className="flex items-center gap-2 text-xs text-gray-400"><Hexagon size={14} /> Source hive</div>
          <div className="font-display font-bold text-gray-900">{batch.source_hive_code ?? '—'}</div>
        </Card>
        <Card className="flex flex-col gap-2">
          <div className="flex items-center gap-2 text-xs text-gray-400"><Calendar size={14} /> Harvest date</div>
          <div className="font-display font-bold text-gray-900">{batch.harvest_date ? formatDate(batch.harvest_date) : '—'}</div>
        </Card>
        <Card className="flex flex-col gap-2">
          <div className="flex items-center gap-2 text-xs text-gray-400"><Scale size={14} /> Quantity</div>
          <div className="font-display font-bold text-gray-900">{formatOrDash(batch.total_quantity_kg, formatWeight)}</div>
        </Card>
        <Card className="flex flex-col gap-2">
          <div className="flex items-center gap-2 text-xs text-gray-400"><ShieldCheck size={14} /> Quality</div>
          <div className="font-display font-bold text-gray-900">{statusLabel(batch.quality_status, 'Pending')}</div>
        </Card>
        <Card className="flex flex-col gap-2">
          <div className="flex items-center gap-2 text-xs text-gray-400"><Link2 size={14} /> Blockchain</div>
          <div className="font-display font-bold text-gray-900">{blockchainStatusLabel(batch.blockchain_status)}</div>
        </Card>
        <Card className="flex flex-col gap-2">
          <div className="flex items-center gap-2 text-xs text-gray-400"><QrCode size={14} /> QR</div>
          <div className="font-display font-bold text-gray-900">{qrStatusLabel(batch.qr_status)}</div>
        </Card>
      </div>

      <div className="flex gap-1 bg-gray-100 p-1 rounded-xl w-fit flex-wrap">
        {tabs.map(item => (
          <button
            key={item.key}
            onClick={() => setTab(item.key)}
            className={`flex items-center gap-1.5 px-4 py-2 rounded-lg text-sm font-medium transition-all ${tab === item.key ? 'bg-white shadow-sm text-honey-700' : 'text-gray-600 hover:text-gray-800'}`}
          >
            {item.icon}{item.label}
          </button>
        ))}
      </div>

      <Card>
        <CardHeader>
          <CardTitle>
            {tab === 'journey' && 'Batch Journey'}
            {tab === 'harvests' && 'Linked Harvests'}
            {tab === 'quality' && 'Quality Records'}
            {tab === 'blockchain' && 'Blockchain Proof'}
            {tab === 'qr' && 'QR & Public Verification'}
          </CardTitle>
        </CardHeader>
        {tab === 'journey' && <JourneyPanel events={batch.events ?? []} />}
        {tab === 'harvests' && <HarvestsPanel harvests={batch.harvests ?? []} />}
        {tab === 'quality' && <QualityPanel quality={batch.quality} />}
        {tab === 'blockchain' && <BlockchainPanel blockchain={batch.blockchain} />}
        {tab === 'qr' && <QRPanel status={batch.qr_status} batchCode={batch.batch_code} />}
      </Card>
    </div>
  )
}
