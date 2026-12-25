import React from 'react'
import { Link } from 'react-router-dom'
import { Brain, Hexagon } from 'lucide-react'
import { useHiveObservations, useHives } from '@/hooks/useData'
import {
  Badge, Card, CardHeader, CardTitle, EmptyState, ErrorBanner, PageHeader,
  SampleDataBadge, Skeleton,
} from '@/components/ui'
import { formatDateTime } from '@/lib/utils'
import type { HiveObservationDto } from '@/types/api'

function ObservationList({ hiveId }: { hiveId: string }) {
  const { data: observations, loading, error } = useHiveObservations(hiveId)

  if (loading) return <Skeleton className="h-16" />
  if (error) return <ErrorBanner message={error} />
  if (observations.length === 0) {
    return <p className="text-sm text-gray-400">No AI observations recorded for this hive.</p>
  }

  return (
    <div className="space-y-2">
      {observations.map((observation: HiveObservationDto) => (
        <div key={observation.id} className="rounded-xl border border-gray-100 bg-gray-50 p-3">
          <div className="flex flex-wrap items-center gap-2">
            <Badge variant="default">{observation.observation_type.replace(/_/g, ' ')}</Badge>
            {observation.advisory && <Badge variant="warning">Advisory</Badge>}
            {observation.is_sample && <SampleDataBadge />}
            <span className="text-xs text-gray-400">{formatDateTime(observation.observed_at)}</span>
          </div>
          <p className="mt-2 text-sm text-gray-700">
            {observation.queen_detected === true
              ? 'Queen detected'
              : observation.queen_detected === false
                ? 'Queen not detected'
                : 'No queen classification'}
            {observation.bee_count != null ? ` · ${observation.bee_count} bees` : ''}
            {observation.confidence != null ? ` · confidence ${(observation.confidence * 100).toFixed(0)}%` : ''}
          </p>
          <p className="mt-1 text-xs text-gray-400">Model: {observation.model_version}</p>
        </div>
      ))}
    </div>
  )
}

export default function AIInsightsPage() {
  const { data: hives, loading, error } = useHives()

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} />}
      <PageHeader
        title="AI Insights"
        description="Advisory queen-bee and activity observations. AI results never confirm harvests, quality, or blockchain records."
      />

      <div className="rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-800">
        Observations are advisory only. Sample records are labelled and are not live model inferences.
      </div>

      {loading ? (
        <div className="space-y-4">
          {[...Array(3)].map((_, index) => <Skeleton key={index} className="h-40" />)}
        </div>
      ) : hives.length === 0 ? (
        <Card>
          <EmptyState icon={<Brain size={40} />} title="No hives available" description="Register a hive to see AI observations." />
        </Card>
      ) : (
        <div className="space-y-4">
          {hives.map(hive => (
            <Card key={hive.id}>
              <CardHeader>
                <div>
                  <CardTitle>
                    <span className="inline-flex items-center gap-2">
                      <Hexagon size={16} className="text-honey-500" />
                      {hive.name}
                    </span>
                  </CardTitle>
                  <p className="mt-1 text-xs text-gray-400">
                    {hive.hive_code} · {hive.apiary?.name ?? 'Unassigned apiary'}
                  </p>
                </div>
                <Link to={`/hives/${hive.id}`} className="text-sm font-medium text-honey-700 hover:text-honey-800">
                  View hive
                </Link>
              </CardHeader>
              <ObservationList hiveId={hive.id} />
            </Card>
          ))}
        </div>
      )}
    </div>
  )
}
