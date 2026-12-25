import React, { useMemo, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { Package, Search, QrCode, ShieldCheck, Clock, CheckCircle, X } from 'lucide-react'
import { useBatches, useHives } from '@/hooks/useData'
import {
  Card, Badge, Input, PageHeader, Skeleton, EmptyState, ErrorBanner, SampleDataBadge,
} from '@/components/ui'
import { formatDate, formatWeight, formatOrDash, isHarvestReadyStatus } from '@/lib/utils'
import type { BatchSummaryDto } from '@/types/api'

type FilterType = 'all' | 'harvest' | 'verified' | 'pending' | 'sample'

function parseFilter(value: string | null): FilterType {
  if (value === 'harvest' || value === 'verified' || value === 'pending' || value === 'sample') return value
  return 'all'
}

function matchesFilter(batch: BatchSummaryDto, filter: FilterType): boolean {
  if (filter === 'all') return true
  if (filter === 'harvest') return isHarvestReadyStatus(batch.status)
  if (filter === 'verified') return batch.blockchain_status.toLowerCase() === 'verified'
  if (filter === 'pending') return batch.blockchain_status.toLowerCase() !== 'verified'
  return batch.is_sample
}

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
  { label: 'Harvest Ready', value: 'harvest', icon: <CheckCircle size={14} /> },
  { label: 'Verified', value: 'verified', icon: <ShieldCheck size={14} /> },
  { label: 'Pending', value: 'pending', icon: <Clock size={14} /> },
  { label: 'Samples', value: 'sample', icon: <Package size={14} /> },
]

export default function BatchesPage() {
  const { data: batches, loading, error } = useBatches()
  const { data: hives } = useHives()
  const [search, setSearch] = useState('')
  const [searchParams, setSearchParams] = useSearchParams()
  const filter = parseFilter(searchParams.get('filter'))
  const hiveParam = searchParams.get('hive')
  const hiveFilter = hiveParam ? hives.find(hive => hive.id === hiveParam) : undefined

  const scoped = useMemo(() => batches.filter(batch => {
    if (!hiveParam) return true
    if (batch.source_hive_id === hiveParam) return true
    return Boolean(hiveFilter && batch.source_hive_code === hiveFilter.hive_code)
  }), [batches, hiveParam, hiveFilter])

  const filtered = useMemo(() => scoped.filter(batch => {
    const query = search.trim().toLowerCase()
    const matchesSearch = !query ||
      batch.batch_code.toLowerCase().includes(query) ||
      batch.public_id.toLowerCase().includes(query) ||
      (batch.source_hive_code ?? '').toLowerCase().includes(query)

    return matchesSearch && matchesFilter(batch, filter)
  }), [scoped, search, filter])

  const countFor = (value: FilterType): number => scoped.filter(batch => matchesFilter(batch, value)).length

  const setFilter = (value: FilterType) => {
    const next = new URLSearchParams(searchParams)
    if (value === 'all') next.delete('filter')
    else next.set('filter', value)
    setSearchParams(next, { replace: true })
  }

  const clearHiveFilter = () => {
    const next = new URLSearchParams(searchParams)
    next.delete('hive')
    setSearchParams(next, { replace: true })
  }

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} />}
      <PageHeader
        title="Honey Batches"
        description={hiveParam
          ? `${scoped.length} ${scoped.length === 1 ? 'batch' : 'batches'} from ${hiveFilter?.hive_code ?? 'selected hive'}`
          : `${batches.length} traceable batches from confirmed harvests`}
      />

      {hiveParam && (
        <div className="flex items-center gap-2 flex-wrap rounded-xl border border-honey-200 bg-honey-50 px-4 py-2 text-sm text-honey-800">
          <span>Source hive filter: <strong>{hiveFilter?.hive_code ?? 'Selected hive'}</strong></span>
          <button
            type="button"
            onClick={clearHiveFilter}
            className="inline-flex items-center gap-1 rounded-lg px-2 py-1 text-xs font-medium hover:bg-honey-100"
            aria-label="Clear hive filter"
          >
            <X size={13} /> Clear
          </button>
        </div>
      )}

      <div className="flex gap-2 flex-wrap">
        {FILTER_TABS.map(tab => (
          <button
            key={tab.value}
            onClick={() => setFilter(tab.value)}
            aria-pressed={filter === tab.value}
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
