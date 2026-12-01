import React, { useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Package, Search, Filter, QrCode, ShieldCheck, Clock } from 'lucide-react'
import { useBatches } from '@/hooks/useData'
import {
  Card, Badge, Input, PageHeader, Skeleton, EmptyState, ErrorBanner, SampleDataBadge,
} from '@/components/ui'
import { formatDate, formatWeight, formatOrDash } from '@/lib/utils'
import type { BatchSummaryDto } from '@/types/api'

type FilterType = 'all' | 'verified' | 'pending' | 'sample'

function statusLabel(value?: string | null, fallback = 'Pending'): string {
  if (!value) return fallback
  return value.replace(/_/g, ' ').replace(/\b\w/g, character => character.toUpperCase())
}

function blockchainLabel(value?: string | null): string {
  const normalized = (value ?? '').toLowerCase()
  if (!normalized || normalized === 'not_anchored') return 'Not anchored'
  if (normalized === 'pending' || normalized === 'submitted') return 'Verification pending'
  return statusLabel(value)
}

function qrLabel(value?: string | null): string {
  return (value ?? '').toLowerCase() === 'generated' ? 'QR available' : 'QR pending'
}

function BatchRow({ batch }: { batch: BatchSummaryDto }) {
  const navigate = useNavigate()

  return (
    <tr
      className="hover:bg-honey-50 cursor-pointer transition-colors"
      onClick={() => navigate(`/batches/${batch.id}`)}
    >
      <td className="px-4 py-3">
        <div className="flex items-center gap-2">
          <div className="font-semibold text-gray-900 text-sm">{batch.batch_code}</div>
          {batch.is_sample && <SampleDataBadge />}
        </div>
        <div className="text-xs text-gray-400">{batch.public_id}</div>
      </td>
      <td className="px-4 py-3 text-sm font-medium text-gray-700">{batch.source_hive_code ?? '—'}</td>
      <td className="px-4 py-3 text-sm text-gray-700 font-medium">{formatDate(batch.harvest_date ?? batch.created_at)}</td>
      <td className="px-4 py-3 text-sm font-semibold text-gray-800">{formatOrDash(batch.total_quantity_kg, formatWeight)}</td>
      <td className="px-4 py-3"><Badge variant="default">{statusLabel(batch.status)}</Badge></td>
      <td className="px-4 py-3"><Badge variant="default">{statusLabel(batch.quality_status, 'Pending')}</Badge></td>
      <td className="px-4 py-3"><Badge variant="default">{blockchainLabel(batch.blockchain_status)}</Badge></td>
      <td className="px-4 py-3"><Badge variant="default">{qrLabel(batch.qr_status)}</Badge></td>
    </tr>
  )
}

const FILTER_TABS: { label: string; value: FilterType; icon: React.ReactNode }[] = [
  { label: 'All', value: 'all', icon: <Package size={14} /> },
  { label: 'Anchored', value: 'verified', icon: <ShieldCheck size={14} /> },
  { label: 'Pending', value: 'pending', icon: <Clock size={14} /> },
  { label: 'Samples', value: 'sample', icon: <Filter size={14} /> },
]

export default function BatchesPage() {
  const { data: batches, loading, error } = useBatches()
  const [search, setSearch] = useState('')
  const [filter, setFilter] = useState<FilterType>('all')

  const filtered = useMemo(() => batches.filter(batch => {
    const query = search.trim().toLowerCase()
    const matchesSearch = !query ||
      batch.batch_code.toLowerCase().includes(query) ||
      batch.public_id.toLowerCase().includes(query) ||
      (batch.source_hive_code ?? '').toLowerCase().includes(query)

    const matchesFilter =
      filter === 'all' ||
      (filter === 'verified' && batch.blockchain_status.toLowerCase() === 'verified') ||
      (filter === 'pending' && batch.blockchain_status.toLowerCase() !== 'verified') ||
      (filter === 'sample' && batch.is_sample)

    return matchesSearch && matchesFilter
  }), [batches, search, filter])

  const countFor = (value: FilterType): number => {
    if (value === 'all') return batches.length
    if (value === 'verified') return batches.filter(batch => batch.blockchain_status.toLowerCase() === 'verified').length
    if (value === 'pending') return batches.filter(batch => batch.blockchain_status.toLowerCase() !== 'verified').length
    return batches.filter(batch => batch.is_sample).length
  }

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} />}
      <PageHeader
        title="Honey Batches"
        description={`${batches.length} traceable batches from confirmed harvests`}
      />

      <div className="flex gap-2 flex-wrap">
        {FILTER_TABS.map(tab => (
          <button
            key={tab.value}
            onClick={() => setFilter(tab.value)}
            className={`flex items-center gap-1.5 px-4 py-2 rounded-xl text-sm font-medium transition-all border ${
              filter === tab.value
                ? 'bg-honey-500 text-white border-honey-500 shadow-honey'
                : 'bg-white text-gray-600 border-gray-200 hover:border-honey-300 hover:text-honey-700'
            }`}
          >
            {tab.icon}{tab.label}
            <span className={`ml-1 px-1.5 py-0.5 rounded-full text-xs ${filter === tab.value ? 'bg-white/20' : 'bg-gray-100'}`}>
              {countFor(tab.value)}
            </span>
          </button>
        ))}
      </div>

      <div className="relative">
        <Search size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400" />
        <Input
          value={search}
          onChange={event => setSearch(event.target.value)}
          placeholder="Search by batch code, public ID, or hive…"
          className="pl-9 max-w-sm"
          aria-label="Search batches"
        />
      </div>

      <Card className="p-0 overflow-hidden">
        {loading ? (
          <div className="p-6 space-y-3">
            {[...Array(5)].map((_, index) => <Skeleton key={index} className="h-12" />)}
          </div>
        ) : filtered.length === 0 ? (
          <div className="p-6">
            <EmptyState
              icon={<Package size={48} />}
              title={batches.length === 0 ? 'No batches available' : 'No batches found'}
              description={batches.length === 0 ? 'Confirmed honey batches will appear here.' : 'Try adjusting your search or filters.'}
            />
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full">
              <thead>
                <tr className="border-b border-gray-100 bg-gray-50">
                  <th className="text-left px-4 py-3 text-xs font-semibold text-gray-500 uppercase tracking-wide">Batch</th>
                  <th className="text-left px-4 py-3 text-xs font-semibold text-gray-500 uppercase tracking-wide">Source Hive</th>
                  <th className="text-left px-4 py-3 text-xs font-semibold text-gray-500 uppercase tracking-wide">Harvest Date</th>
                  <th className="text-left px-4 py-3 text-xs font-semibold text-gray-500 uppercase tracking-wide">Quantity</th>
                  <th className="text-left px-4 py-3 text-xs font-semibold text-gray-500 uppercase tracking-wide">Status</th>
                  <th className="text-left px-4 py-3 text-xs font-semibold text-gray-500 uppercase tracking-wide">Quality</th>
                  <th className="text-left px-4 py-3 text-xs font-semibold text-gray-500 uppercase tracking-wide">Blockchain</th>
                  <th className="text-left px-4 py-3 text-xs font-semibold text-gray-500 uppercase tracking-wide">QR</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-gray-50">
                {filtered.map(batch => <BatchRow key={batch.id} batch={batch} />)}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <p className="flex items-center gap-1.5 text-xs text-gray-400">
        <QrCode size={13} /> QR codes are not proof of blockchain verification.
      </p>
    </div>
  )
}
