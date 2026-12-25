import React, { useMemo } from 'react'
import { Link } from 'react-router-dom'
import { FileText, Hexagon, Package, ShieldCheck, Activity } from 'lucide-react'
import { useBatches, useHives } from '@/hooks/useData'
import {
  Card, CardHeader, CardTitle, ErrorBanner, PageHeader, Skeleton,
} from '@/components/ui'
import { formatWeight, formatOrDash, isActiveBatchStatus, isHarvestReadyStatus } from '@/lib/utils'

export default function ReportsPage() {
  const { data: hives, loading: hivesLoading, error: hivesError } = useHives()
  const { data: batches, loading: batchesLoading, error: batchesError } = useBatches()

  const summary = useMemo(() => {
    const hiveStatus = { healthy: 0, warning: 0, critical: 0, inactive: 0 }
    for (const hive of hives) {
      const status = hive.status in hiveStatus ? hive.status : 'inactive'
      hiveStatus[status as keyof typeof hiveStatus] += 1
    }
    const totalWeight = batches.reduce((sum, batch) => sum + (batch.total_quantity_kg ?? 0), 0)
    const withWeight = batches.filter(batch => batch.total_quantity_kg != null).length
    const sampleHives = hives.filter(hive => hive.is_sample).length
    const sampleBatches = batches.filter(batch => batch.is_sample).length
    return {
      hiveStatus,
      totalWeight,
      withWeight,
      sampleHives,
      sampleBatches,
      productionHives: hives.length - sampleHives,
      activeBatches: batches.filter(batch => isActiveBatchStatus(batch.status)).length,
      harvestReady: batches.filter(batch => isHarvestReadyStatus(batch.status)).length,
      verified: batches.filter(batch => batch.blockchain_status.toLowerCase() === 'verified').length,
    }
  }, [hives, batches])

  const loading = hivesLoading || batchesLoading

  return (
    <div className="space-y-6">
      {(hivesError || batchesError) && <ErrorBanner message={hivesError ?? batchesError ?? 'Unable to load report data'} />}
      <PageHeader
        title="Reports"
        description="Live summaries from your ownership-scoped hives and honey batches. Sample records are counted separately where labelled."
      />

      {loading ? (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          {[...Array(4)].map((_, index) => <Skeleton key={index} className="h-40" />)}
        </div>
      ) : (
        <>
          <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
            <Card className="flex items-center gap-3">
              <Hexagon size={20} className="text-honey-600" />
              <div><div className="text-xs text-gray-400">Total hives</div><div className="text-2xl font-bold text-gray-800">{hives.length}</div></div>
            </Card>
            <Card className="flex items-center gap-3">
              <Activity size={20} className="text-sage-600" />
              <div><div className="text-xs text-gray-400">Active batches</div><div className="text-2xl font-bold text-gray-800">{summary.activeBatches}</div></div>
            </Card>
            <Card className="flex items-center gap-3">
              <Package size={20} className="text-amber-600" />
              <div><div className="text-xs text-gray-400">Harvest ready</div><div className="text-2xl font-bold text-gray-800">{summary.harvestReady}</div></div>
            </Card>
            <Card className="flex items-center gap-3">
              <ShieldCheck size={20} className="text-sky-600" />
              <div><div className="text-xs text-gray-400">Verified batches</div><div className="text-2xl font-bold text-gray-800">{summary.verified}</div></div>
            </Card>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            <Card>
              <CardHeader>
                <CardTitle>Hive health breakdown</CardTitle>
              </CardHeader>
              <dl className="space-y-2 text-sm">
                {(['healthy', 'warning', 'critical', 'inactive'] as const).map(status => (
                  <div key={status} className="flex items-center justify-between rounded-xl bg-gray-50 px-3 py-2">
                    <dt className="capitalize text-gray-600">{status}</dt>
                    <dd className="font-semibold text-gray-800">{summary.hiveStatus[status]}</dd>
                  </div>
                ))}
              </dl>
              <p className="mt-3 text-xs text-gray-400">
                {summary.productionHives} production {summary.productionHives === 1 ? 'hive' : 'hives'} · {summary.sampleHives} labelled sample {summary.sampleHives === 1 ? 'hive' : 'hives'}
              </p>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle>Honey batches</CardTitle>
              </CardHeader>
              <dl className="space-y-2 text-sm">
                <div className="flex items-center justify-between rounded-xl bg-gray-50 px-3 py-2">
                  <dt className="text-gray-600">Total batches</dt>
                  <dd className="font-semibold text-gray-800">{batches.length}</dd>
                </div>
                <div className="flex items-center justify-between rounded-xl bg-gray-50 px-3 py-2">
                  <dt className="text-gray-600">Recorded quantity</dt>
                  <dd className="font-semibold text-gray-800">
                    {summary.withWeight > 0 ? formatWeight(Number(summary.totalWeight.toFixed(2))) : formatOrDash(null, formatWeight)}
                  </dd>
                </div>
                <div className="flex items-center justify-between rounded-xl bg-gray-50 px-3 py-2">
                  <dt className="text-gray-600">Verified batches</dt>
                  <dd className="font-semibold text-gray-800">{summary.verified} / {batches.length}</dd>
                </div>
              </dl>
              <p className="mt-3 text-xs text-gray-400">
                Quantity is the sum of recorded batch quantities only; it excludes unrecorded weights. {summary.sampleBatches} labelled sample {summary.sampleBatches === 1 ? 'batch' : 'batches'} included.
              </p>
            </Card>
          </div>

          <Card className="flex flex-wrap items-center gap-3">
            <FileText size={18} className="text-honey-600" />
            <span className="text-sm text-gray-600">Detailed views:</span>
            <Link to="/hives" className="text-sm font-medium text-honey-700 underline hover:text-honey-800">Hives</Link>
            <Link to="/batches" className="text-sm font-medium text-honey-700 underline hover:text-honey-800">Batches</Link>
            <Link to="/blockchain" className="text-sm font-medium text-honey-700 underline hover:text-honey-800">Blockchain records</Link>
            <Link to="/openings" className="text-sm font-medium text-honey-700 underline hover:text-honey-800">Opening history</Link>
          </Card>
        </>
      )}
    </div>
  )
}
