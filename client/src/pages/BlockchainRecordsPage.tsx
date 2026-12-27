import React, { useMemo } from 'react'
import { Link } from 'react-router-dom'
import { Link2, ShieldCheck, Clock, ShieldAlert } from 'lucide-react'
import { useBatches } from '@/hooks/useData'
import {
  Badge, Card, CardHeader, CardTitle, EmptyState, ErrorBanner, PageHeader,
  SampleDataBadge, Skeleton,
} from '@/components/ui'
import { formatDate, formatWeight, formatOrDash } from '@/lib/utils'

function statusVariant(status: string): 'verified' | 'warning' | 'critical' | 'default' {
  const normalized = status.toLowerCase()
  if (normalized === 'verified' || normalized === 'confirmed') return 'verified'
  if (normalized === 'failed' || normalized === 'mismatch' || normalized === 'verification_failed') return 'critical'
  if (normalized === 'pending' || normalized === 'submitted') return 'warning'
  return 'default'
}

function statusLabel(status: string): string {
  const normalized = (status || 'not_anchored').toLowerCase()
  if (normalized === 'not_anchored') return 'not anchored'
  if (normalized === 'pending') return 'queued'
  if (normalized === 'submitted') return 'awaiting confirmations'
  if (normalized === 'confirmed') return 'confirmed'
  if (normalized === 'mismatch') return 'verification mismatch'
  if (normalized === 'verification_failed') return 'verification failed'
  return normalized.replace(/_/g, ' ')
}

export default function BlockchainRecordsPage() {
  const { data: batches, loading, error } = useBatches()

  const counts = useMemo(() => {
    const result = { verified: 0, pending: 0, failed: 0, notAnchored: 0 }
    for (const batch of batches) {
      const status = (batch.blockchain_status ?? 'not_anchored').toLowerCase()
      if (status === 'verified' || status === 'confirmed') result.verified += 1
      else if (status === 'pending' || status === 'submitted') result.pending += 1
      else if (status === 'failed' || status === 'mismatch' || status === 'verification_failed') result.failed += 1
      else result.notAnchored += 1
    }
    return result
  }, [batches])

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} />}
      <PageHeader
        title="Blockchain Records"
        description="Anchoring status for honey batches. A record is only verified when its fingerprint has been checked against the anchored value."
      />

      <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
        <Card className="flex items-center gap-3">
          <ShieldCheck size={20} className="text-sage-600" />
          <div><div className="text-xs text-gray-400">Verified</div><div className="text-xl font-bold text-gray-800">{counts.verified}</div></div>
        </Card>
        <Card className="flex items-center gap-3">
          <Clock size={20} className="text-amber-600" />
          <div><div className="text-xs text-gray-400">Pending / submitted</div><div className="text-xl font-bold text-gray-800">{counts.pending}</div></div>
        </Card>
        <Card className="flex items-center gap-3">
          <ShieldAlert size={20} className="text-red-600" />
          <div><div className="text-xs text-gray-400">Failed</div><div className="text-xl font-bold text-gray-800">{counts.failed}</div></div>
        </Card>
        <Card className="flex items-center gap-3">
          <Link2 size={20} className="text-gray-400" />
          <div><div className="text-xs text-gray-400">Not anchored</div><div className="text-xl font-bold text-gray-800">{counts.notAnchored}</div></div>
        </Card>
      </div>

      {loading ? (
        <Card className="p-6 space-y-3">
          {[...Array(4)].map((_, index) => <Skeleton key={index} className="h-12" />)}
        </Card>
      ) : batches.length === 0 ? (
        <Card>
          <EmptyState icon={<Link2 size={40} />} title="No traceability records" description="Confirmed honey batches will appear here with their anchoring status." />
        </Card>
      ) : (
        <Card className="p-0 overflow-hidden">
          <CardHeader className="px-5 pt-5">
            <CardTitle>Batch anchoring status</CardTitle>
          </CardHeader>
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-gray-100 text-left text-xs uppercase tracking-wide text-gray-400">
                  <th className="px-5 py-3 font-medium">Batch</th>
                  <th className="px-5 py-3 font-medium">Source hive</th>
                  <th className="px-5 py-3 font-medium">Quantity</th>
                  <th className="px-5 py-3 font-medium">Harvest date</th>
                  <th className="px-5 py-3 font-medium">Anchoring status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-gray-50">
                {batches.map(batch => (
                  <tr key={batch.id} className="hover:bg-honey-50/40">
                    <td className="px-5 py-3">
                      <Link to={`/batches/${batch.id}`} className="font-semibold text-honey-700 hover:text-honey-800">
                        {batch.batch_code}
                      </Link>
                      {batch.is_sample && <span className="ml-2 inline-block align-middle"><SampleDataBadge /></span>}
                    </td>
                    <td className="px-5 py-3 text-gray-600">{batch.source_hive_code ?? '—'}</td>
                    <td className="px-5 py-3 text-gray-600">{formatOrDash(batch.total_quantity_kg, formatWeight)}</td>
                    <td className="px-5 py-3 text-gray-600">{batch.harvest_date ? formatDate(batch.harvest_date) : '—'}</td>
                    <td className="px-5 py-3">
                      <Badge variant={statusVariant(batch.blockchain_status)}>
                        {statusLabel(batch.blockchain_status)}
                      </Badge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>
      )}
    </div>
  )
}
