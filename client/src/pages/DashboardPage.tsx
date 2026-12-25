import React from 'react'
import { useNavigate } from 'react-router-dom'
import {
  Hexagon, Package, CheckCircle, ShieldCheck, AlertTriangle,
  XCircle, TrendingUp, Activity, Scale, Brain,
} from 'lucide-react'
import {
  ResponsiveContainer, XAxis, YAxis, Tooltip as ReTooltip, CartesianGrid, AreaChart, Area,
} from 'recharts'
import {
  useDashboardKPIs, useHives, useBatches, useAIInsights,
  useLatestReading, useSensorReadings, readingSourceLabel,
} from '@/hooks/useData'
import {
  StatCard, Card, CardHeader, CardTitle, Badge, Skeleton, EmptyState,
  ErrorBanner, NoDataSourceLabel, SampleDataBadge,
} from '@/components/ui'
import { formatDate, timeAgo, formatTemp, formatHumidity, formatWeight, formatDateTime, formatOrDash, isActiveBatchStatus, isHarvestReadyStatus } from '@/lib/utils'
import type { Hive } from '@/lib/supabase'
import { useApiary } from '@/contexts/ApiaryContext'
import HarvestGoalCard from '@/components/harvest/HarvestGoalCard'

function HiveCard({ hive }: { hive: Hive }) {
  const { data: reading } = useLatestReading(hive.id)
  const navigate = useNavigate()

  const statusVariant = (hive.status === 'healthy' ? 'healthy' : hive.status === 'warning' ? 'warning' : hive.status === 'critical' ? 'critical' : 'inactive') as 'healthy' | 'warning' | 'critical' | 'inactive'

  return (
    <Card
      className="hover:shadow-card-hover hover:-translate-y-0.5 transition-all duration-200 cursor-pointer"
      onClick={() => navigate(`/hives/${hive.id}`)}
    >
      <div className="flex items-start justify-between mb-3">
        <div>
          <div className="font-display font-bold text-gray-900 text-sm">{hive.hive_code}</div>
          <div className="text-xs text-gray-400">{hive.name}</div>
        </div>
        <div className="flex flex-col items-end gap-1">
          <Badge variant={statusVariant} className="capitalize">{hive.status}</Badge>
          {hive.is_sample && <SampleDataBadge />}
        </div>
      </div>
      <div className="grid grid-cols-2 gap-2 text-xs">
        <div className="bg-honey-50 rounded-lg p-2">
          <div className="text-gray-400 mb-0.5">Temp</div>
          <div className="font-semibold text-honey-700">{formatOrDash(reading?.temperature, formatTemp)}</div>
        </div>
        <div className="bg-sky-50 rounded-lg p-2">
          <div className="text-gray-400 mb-0.5">Humidity</div>
          <div className="font-semibold text-sky-700">{formatOrDash(reading?.humidity, formatHumidity)}</div>
        </div>
        <div className="bg-sage-50 rounded-lg p-2">
          <div className="text-gray-400 mb-0.5">Weight</div>
          <div className="font-semibold text-sage-700">{formatOrDash(reading?.weight, formatWeight)}</div>
        </div>
        <div className="bg-purple-50 rounded-lg p-2">
          <div className="text-gray-400 mb-0.5">Activity</div>
          <div className="font-semibold text-purple-700">
            <NoDataSourceLabel compact />
          </div>
        </div>
      </div>
    </Card>
  )
}

function ActivityFeed({ hives }: { hives: Hive[] }) {
  const { data: insights, error } = useAIInsights()
  const recent = insights.slice(0, 5)
  const hiveById = new Map(hives.map(hive => [hive.id, hive]))

  return (
    <Card>
      <CardHeader>
        <CardTitle>Advisory Observations</CardTitle>
        <Brain size={18} className="text-honey-500" />
      </CardHeader>
      <div className="space-y-3">
        {error && <ErrorBanner message={error} />}
        {recent.length === 0 && (
          <EmptyState
            title="No advisory observations here"
            description="Advisory model output, including sample rows, is available on each hive's detail page."
          />
        )}
        {recent.map(insight => {
          const hive = hiveById.get(insight.hive_id)
          const severityColors = {
            success: 'bg-sage-50 border-sage-200 text-sage-700',
            warning: 'bg-amber-50 border-amber-200 text-amber-700',
            critical: 'bg-red-50 border-red-200 text-red-700',
            info:    'bg-sky-50 border-sky-200 text-sky-700',
          }
          return (
            <div key={insight.id} className={`border rounded-xl p-3 ${severityColors[insight.severity]}`}>
              <div className="flex items-center justify-between mb-1">
                <span className="font-semibold text-xs">{hive?.hive_code} · {insight.type}</span>
                <span className="text-xs opacity-70">{timeAgo(insight.created_at)}</span>
              </div>
              <p className="text-xs opacity-80 leading-relaxed">{insight.message}</p>
            </div>
          )
        })}
      </div>
    </Card>
  )
}

function WeightTrendChart({ hiveId, hiveCode, isSample }: { hiveId?: string; hiveCode?: string; isSample?: boolean }) {
  const { data: readings, loading, error } = useSensorReadings(hiveId, 1)

  const data = readings.map(r => ({
    time: new Date(r.recorded_at).toLocaleTimeString('en-AU', { hour: '2-digit', minute: '2-digit' }),
    weight: r.weight,
  }))
  const latest = readings[readings.length - 1] as { recorded_at: string; source?: string } | undefined

  return (
    <Card>
      <CardHeader>
        <div className="flex items-center gap-2">
          <CardTitle>{hiveCode ? `${hiveCode} – Weight Trend (24h)` : 'Weight Trend (24h)'}</CardTitle>
          {isSample && <SampleDataBadge />}
        </div>
        <Scale size={18} className="text-honey-500" />
      </CardHeader>
      {error && <ErrorBanner message={error} />}
      {loading ? (
        <Skeleton className="h-[180px]" />
      ) : data.length === 0 ? (
        <EmptyState title="No telemetry yet" description="No readings have been received for this hive." />
      ) : (
        <ResponsiveContainer width="100%" height={180}>
          <AreaChart data={data} margin={{ top: 5, right: 10, left: -20, bottom: 5 }}>
            <defs>
              <linearGradient id="weightGrad" x1="0" y1="0" x2="0" y2="1">
                <stop offset="5%" stopColor="#f59e0b" stopOpacity={0.25} />
                <stop offset="95%" stopColor="#f59e0b" stopOpacity={0} />
              </linearGradient>
            </defs>
            <CartesianGrid strokeDasharray="3 3" stroke="#f3f4f6" />
            <XAxis dataKey="time" tick={{ fontSize: 10 }} interval={3} />
            <YAxis tick={{ fontSize: 10 }} domain={['auto', 'auto']} />
            <ReTooltip
              contentStyle={{ fontSize: 12, borderRadius: 12, border: '1px solid #fde68a' }}
              formatter={(v: unknown) => [`${String(v ?? '')} kg`, 'Weight']}
            />
            <Area type="monotone" dataKey="weight" stroke="#f59e0b" strokeWidth={2} fill="url(#weightGrad)" dot={false} connectNulls={false} />
          </AreaChart>
        </ResponsiveContainer>
      )}
      {latest && !loading && (
        <p className="mt-2 text-xs text-gray-400">
          Latest reading {formatDateTime(latest.recorded_at)} · {readingSourceLabel(latest.source)}
        </p>
      )}
    </Card>
  )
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

function RecentBatches() {
  const { data: batches, loading, error } = useBatches()
  const navigate = useNavigate()
  const recent = batches.slice(0, 5)

  return (
    <Card>
      <CardHeader>
        <CardTitle>Recent Batches</CardTitle>
        <Package size={18} className="text-honey-500" />
      </CardHeader>
      <div className="space-y-2">
        {error && <ErrorBanner message={error} />}
        {loading ? (
          [...Array(3)].map((_, index) => <Skeleton key={index} className="h-14" />)
        ) : recent.length === 0 ? (
          <EmptyState title="No batches available" description="Confirmed honey batches will appear here." />
        ) : recent.map(batch => (
          <div
            key={batch.id}
            className="flex items-center justify-between p-3 rounded-xl hover:bg-honey-50 cursor-pointer transition-colors"
            onClick={() => navigate(`/batches/${batch.id}`)}
          >
            <div>
              <div className="flex items-center gap-2">
                <span className="font-semibold text-sm text-gray-800">{batch.batch_code}</span>
                {batch.is_sample && <SampleDataBadge />}
              </div>
              <div className="text-xs text-gray-400">{batch.source_hive_code ?? 'Unknown hive'} · {formatDate(batch.harvest_date ?? batch.created_at)}</div>
            </div>
            <div className="flex items-center gap-2">
              <span className="text-sm font-medium text-gray-600">{formatOrDash(batch.total_quantity_kg, formatWeight)}</span>
              <Badge variant={batch.blockchain_status === 'verified' ? 'verified' : 'warning'}>
                {blockchainLabel(batch.blockchain_status)}
              </Badge>
            </div>
          </div>
        ))}
      </div>
    </Card>
  )
}

export default function DashboardPage() {
  const { data: kpis, loading: kpiLoading, error: kpiError } = useDashboardKPIs()
  const { data: hives, loading: hivesLoading, error: hivesError } = useHives()
  const { data: batches, loading: batchesLoading, error: batchesError } = useBatches()
  const { selectedApiaryId } = useApiary()
  const productionHives = hives.filter(hive => !hive.is_sample)
  const firstHive = productionHives[0]
  const sampleCount = hives.length - productionHives.length
  const apiaryHiveIds = new Set(hives.map(hive => hive.id))
  const scopedBatches = selectedApiaryId
    ? batches.filter(batch => batch.source_hive_id != null && apiaryHiveIds.has(batch.source_hive_id))
    : batches
  const activeBatches = scopedBatches.filter(batch => isActiveBatchStatus(batch.status)).length
  const harvestReady = scopedBatches.filter(batch => isHarvestReadyStatus(batch.status)).length
  const verifiedBatches = scopedBatches.filter(batch => batch.blockchain_status.toLowerCase() === 'verified').length

  return (
    <div className="space-y-8">
      {/* Header */}
      <div>
        <h1 className="font-display font-bold text-2xl text-gray-900">Dashboard</h1>
        <p className="text-gray-500 text-sm mt-1">AI-powered honey traceability & smart hive monitoring</p>
      </div>

      {hivesError && <ErrorBanner message={hivesError} />}
      {kpiError && <ErrorBanner message={kpiError} />}
      {batchesError && <ErrorBanner message={batchesError} />}

      {/* KPI Cards */}
      <div className="grid grid-cols-2 sm:grid-cols-4 gap-4">
        <StatCard label="Total Apiaries"   value={kpis.totalApiaries}   icon={<span>🌿</span>}          color="sage"  loading={kpiLoading} />
        <StatCard label="Total Hives"       value={kpis.totalHives}       icon={<Hexagon size={18} />}    color="honey" loading={kpiLoading} />
        <StatCard label="Healthy Hives"     value={kpis.healthyHives}     icon={<CheckCircle size={18} />} color="sage"  loading={kpiLoading} />
        <StatCard label="Warning Hives"     value={kpis.warningHives}     icon={<AlertTriangle size={18} />} color="honey" loading={kpiLoading} />
      </div>

      <div className="grid grid-cols-2 sm:grid-cols-4 gap-4">
        <StatCard label="Critical Hives"   value={kpis.criticalHives}    icon={<XCircle size={18} />}      color="red"   loading={kpiLoading} />
        <StatCard label="Active Batches"   value={activeBatches} icon={<Activity size={18} />}  color="honey" loading={batchesLoading} trend={{ direction: 'neutral', label: `${scopedBatches.length} total` }} />
        <StatCard label="Harvest Ready"    value={harvestReady} icon={<TrendingUp size={18} />} color="sage"  loading={batchesLoading} trend={{ direction: 'neutral', label: 'not yet packaged' }} />
        <StatCard label="Verified Batches" value={verifiedBatches} icon={<ShieldCheck size={18} />} color="sky" loading={batchesLoading} trend={{ direction: 'neutral', label: 'fingerprint verified' }} />
      </div>

      {/* Main content */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <div className="lg:col-span-2 space-y-6">
          {firstHive ? (
            <HarvestGoalCard hive={firstHive} compact />
          ) : (
            <Card>
              <CardHeader>
                <CardTitle className="text-base">Harvest Goal</CardTitle>
              </CardHeader>
              <EmptyState
                title="No production hive available"
                description={sampleCount > 0
                  ? `${sampleCount} labelled sample ${sampleCount === 1 ? 'hive is' : 'hives are'} available on the Hives page, but sample data is not used for live harvest-goal monitoring.`
                  : 'No hive is available yet. Add a hive to monitor its harvest goal.'}
              />
            </Card>
          )}
          <WeightTrendChart hiveId={firstHive?.id} hiveCode={firstHive?.hive_code} isSample={firstHive?.is_sample} />
          <RecentBatches />
        </div>
        <div>
          <ActivityFeed hives={hives} />
        </div>
      </div>

      {/* Hive status grid */}
      <div>
        <div className="flex items-center justify-between mb-4">
          <h2 className="font-display font-semibold text-lg text-gray-800">Hive Overview</h2>
          <span className="text-sm text-gray-400">{hives.length} hives</span>
        </div>
        {hivesLoading ? (
          <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6 gap-3">
            {[...Array(6)].map((_, i) => <Skeleton key={i} className="h-36" />)}
          </div>
        ) : (
          <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6 gap-3">
            {hives.map(hive => <HiveCard key={hive.id} hive={hive} />)}
          </div>
        )}
      </div>
    </div>
  )
}
