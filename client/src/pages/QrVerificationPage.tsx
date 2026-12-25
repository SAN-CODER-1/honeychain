import React, { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { QRCodeSVG } from 'qrcode.react'
import { QrCode, Search, ExternalLink } from 'lucide-react'
import { useBatches } from '@/hooks/useData'
import {
  Card, EmptyState, ErrorBanner, Input, PageHeader, SampleDataBadge, Skeleton,
} from '@/components/ui'
import { generateBatchQR } from '@/lib/utils'

export default function QrVerificationPage() {
  const { data: batches, loading, error } = useBatches()
  const [search, setSearch] = useState('')

  const filtered = useMemo(() => {
    const query = search.trim().toLowerCase()
    if (!query) return batches
    return batches.filter(batch =>
      batch.batch_code.toLowerCase().includes(query) ||
      (batch.source_hive_code ?? '').toLowerCase().includes(query),
    )
  }, [batches, search])

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} />}
      <PageHeader
        title="QR Verification"
        description="Public verification QR codes for eligible honey batches. A QR code opens the public batch page; it does not by itself confirm blockchain verification."
      />

      <div className="relative">
        <Search size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400" />
        <Input
          value={search}
          onChange={event => setSearch(event.target.value)}
          placeholder="Search by batch code or hive…"
          className="pl-9 max-w-sm"
          aria-label="Search QR batch codes"
        />
      </div>

      {loading ? (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4">
          {[...Array(3)].map((_, index) => <Skeleton key={index} className="h-64" />)}
        </div>
      ) : filtered.length === 0 ? (
        <Card>
          <EmptyState
            icon={<QrCode size={40} />}
            title={batches.length === 0 ? 'No batches available' : 'No matching batches'}
            description={batches.length === 0 ? 'Confirmed honey batches receive public verification links.' : 'Try a different batch code or hive.'}
          />
        </Card>
      ) : (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4">
          {filtered.map(batch => {
            const verifyUrl = generateBatchQR(batch.batch_code)
            return (
              <Card key={batch.id} className="flex flex-col items-center gap-3 text-center">
                <div className="flex items-center gap-2">
                  <Link to={`/batches/${batch.id}`} className="font-semibold text-honey-700 hover:text-honey-800">
                    {batch.batch_code}
                  </Link>
                  {batch.is_sample && <SampleDataBadge />}
                </div>
                <div className="rounded-xl border border-honey-100 bg-white p-3">
                  <QRCodeSVG value={verifyUrl} size={144} bgColor="#ffffff" fgColor="#111827" title={`QR code for ${batch.batch_code}`} />
                </div>
                <p className="text-xs text-gray-400">
                  {batch.source_hive_code ?? 'Unknown hive'} · status {(batch.blockchain_status ?? 'not_anchored').replace(/_/g, ' ')}
                </p>
                <a
                  href={verifyUrl}
                  target="_blank"
                  rel="noreferrer"
                  className="inline-flex items-center gap-1 break-all text-xs font-medium text-honey-700 hover:text-honey-800 underline"
                >
                  <ExternalLink size={12} className="shrink-0" /> Public verification page
                </a>
              </Card>
            )
          })}
        </div>
      )}
    </div>
  )
}
