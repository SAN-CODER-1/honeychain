import { useEffect, useState, useCallback } from 'react'
import { useParams, useNavigate } from 'react-router-dom'
import {
  ArrowLeft, Thermometer, Droplets, Scale, Activity, Crown, Package,
  Brain, DoorOpen, BarChart2, Hexagon, MapPin, Calendar,
} from 'lucide-react'
import {
  ResponsiveContainer, AreaChart, Area, XAxis, YAxis, Tooltip as ReTooltip, CartesianGrid,
} from 'recharts'
import {
  useHive, useLatestReading, useSensorReadings, useBatches,
  useHiveObservations, useHiveOpenings, useRealtimeSensor, useHiveWeight,
  recalibrateHiveWeight, readingSourceLabel,
} from '@/hooks/useData'
import type { LiveReading } from '@/hooks/useData'
import type { HiveObservationDto, DeviceEventDto, DeviceEventsResponse } from '@/types/api'
import {
  Card, CardHeader, CardTitle, Badge, Button, Input, Skeleton, EmptyState,
  PageHeader, ErrorBanner, SampleDataBadge,
} from '@/components/ui'
import {
  formatTemp, formatHumidity, formatWeight, formatDate, formatDateTime, formatOrDash, timeAgo,
} from '@/lib/utils'
import type { SensorReading } from '@/lib/supabase'
import * as apiClient from '@/lib/apiClient'
import { useToast } from '@/components/notifications/toast-context'
import HarvestGoalCard from '@/components/harvest/HarvestGoalCard'

const TIME_FILTERS = [
  { label: '24h', days: 1 },
  { label: '7d', days: 7 },
  { label: '30d', days: 30 },
]

function statusLabel(value?: string | null, fallback = 'Pending'): string {
  if (!value) return fallback
  return value.replace(/_/g, ' ').replace(/\b\w/g, character => character.toUpperCase())
}

function observationLabel(observation: HiveObservationDto): string {
  return observation.is_sample
    ? 'Advisory sample — not live AI data'
    : 'Advisory model output'
}

function queenLabel(value: boolean | null): string {
  if (value === null || value === undefined) return '—'
  return value ? 'Detected' : 'Not detected'
}

function SensorChart({ hiveId }: { hiveId: string }) {
  const [days, setDays] = useState(7)
  const { data: readings, loading, error } = useSensorReadings(hiveId, days)

  const latest = readings[readings.length - 1]
  const chartData = readings.map(r => ({
    time: new Date(r.recorded_at).toLocaleString('en-AU', { month: 'short', day: 'numeric', hour: '2-digit' }),
    temperature: r.temperature,
    humidity: r.humidity,
    weight: r.weight,
  }))

  const metricOptions = [
    { key: 'temperature', label: 'Temperature (°C)', color: '#f59e0b', unit: '°C' },
    { key: 'humidity', label: 'Humidity (%)', color: '#0ea5e9', unit: '%' },
    { key: 'weight', label: 'Weight (kg)', color: '#22c55e', unit: ' kg' },
  ]
  const [metric, setMetric] = useState(metricOptions[0])
  const activeMetric = metricOptions.find(m => m.key === metric.key) ?? metricOptions[0]

  return (
    <Card>
      <CardHeader>
        <CardTitle>Sensor History</CardTitle>
        <div className="flex gap-2">
          {TIME_FILTERS.map(f => (
            <button
              key={f.days}
              onClick={() => setDays(f.days)}
              className={`px-3 py-1 rounded-lg text-xs font-medium transition-all ${days === f.days ? 'bg-honey-500 text-white' : 'bg-gray-100 text-gray-600 hover:bg-honey-100'}`}
            >
              {f.label}
            </button>
          ))}
        </div>
      </CardHeader>
      {error && <ErrorBanner message={error} />}
      <div className="flex gap-2 mb-4 flex-wrap items-center">
        {metricOptions.map(m => (
          <button
            key={m.key}
            onClick={() => setMetric(m)}
            className={`px-3 py-1.5 rounded-xl text-xs font-medium transition-all border ${activeMetric.key === m.key ? 'border-transparent text-white' : 'border-gray-200 text-gray-600 hover:bg-gray-50'}`}
            style={activeMetric.key === m.key ? { backgroundColor: m.color } : {}}
          >
            {m.label}
          </button>
        ))}
        <span className="text-xs text-gray-400">Bee activity is advisory only (see observations below)</span>
      </div>
      {loading ? (
        <Skeleton className="h-[220px]" />
      ) : readings.length === 0 ? (
        <EmptyState title="No data in range" description="No readings were received for this time range" />
      ) : (
        <ResponsiveContainer width="100%" height={220}>
          <AreaChart data={chartData} margin={{ top: 5, right: 10, left: -15, bottom: 5 }}>
            <defs>
              <linearGradient id="chartGrad" x1="0" y1="0" x2="0" y2="1">
                <stop offset="5%" stopColor={activeMetric.color} stopOpacity={0.3} />
                <stop offset="95%" stopColor={activeMetric.color} stopOpacity={0} />
              </linearGradient>
            </defs>
            <CartesianGrid strokeDasharray="3 3" stroke="#f3f4f6" />
            <XAxis dataKey="time" tick={{ fontSize: 10 }} interval={Math.floor(chartData.length / 8)} />
            <YAxis tick={{ fontSize: 10 }} domain={['auto', 'auto']} />
            <ReTooltip
              contentStyle={{ fontSize: 12, borderRadius: 12 }}
              formatter={(v: unknown) => [`${String(v ?? '')}${activeMetric.unit}`, activeMetric.label]}
            />
            <Area
              type="monotone"
              dataKey={activeMetric.key}
              stroke={activeMetric.color}
              strokeWidth={2}
              fill="url(#chartGrad)"
              dot={false}
              connectNulls={false}
            />
          </AreaChart>
        </ResponsiveContainer>
      )}
      {latest && !loading && (
        <p className="mt-2 text-xs text-gray-400">
          Latest reading {formatDateTime(latest.recorded_at)} ({timeAgo(latest.recorded_at)}) · {readingSourceLabel(latest.source)}
        </p>
      )}
    </Card>
  )
}

function QueenExcluder() {
  const [frame, setFrame] = useState(0)
  useEffect(() => {
    const t = setInterval(() => setFrame(f => (f + 1) % 60), 100)
    return () => clearInterval(t)
  }, [])

  const bees = [
    { x: Math.sin(frame * 0.1) * 40 + 50, y: Math.cos(frame * 0.08) * 20 + 30 },
    { x: Math.cos(frame * 0.12) * 30 + 60, y: Math.sin(frame * 0.09) * 25 + 50 },
    { x: Math.sin(frame * 0.07 + 1) * 35 + 40, y: Math.cos(frame * 0.11 + 2) * 18 + 40 },
    { x: Math.cos(frame * 0.09 + 2) * 45 + 55, y: Math.sin(frame * 0.13) * 22 + 60 },
  ]

  return (
    <Card>
      <CardHeader>
        <CardTitle>Smart Queen Excluder</CardTitle>
        <Crown size={18} className="text-honey-500" />
      </CardHeader>
      <p className="mb-2 text-xs text-gray-400">Decorative preview — not live AI data</p>
      <div className="relative bg-honey-50 rounded-xl overflow-hidden h-40 mb-4">
        <svg width="100%" height="100%" viewBox="0 0 120 100">
          {[...Array(8)].map((_, i) => (
            <line key={i} x1={10 + i * 14} y1="35" x2={10 + i * 14} y2="65" stroke="#fcd34d" strokeWidth="2" strokeDasharray="2 3" />
          ))}
          <rect x="5" y="32" width="110" height="5" fill="#f59e0b" rx="2" />
          <rect x="5" y="63" width="110" height="5" fill="#f59e0b" rx="2" />
          <text x="60" y="22" textAnchor="middle" fontSize="8" fill="#92400e" fontWeight="bold">QUEEN EXCLUDER</text>
          <text x="60" y="85" textAnchor="middle" fontSize="7" fill="#6b7280">Brood Box</text>
          <text x="60" y="12" textAnchor="middle" fontSize="7" fill="#6b7280">Honey Super</text>
          {bees.map((bee, i) => (
            <g key={i} transform={`translate(${bee.x}, ${bee.y})`}>
              <ellipse rx="5" ry="3" fill="#fbbf24" stroke="#d97706" strokeWidth="0.5" />
              <ellipse rx="3.5" ry="2" transform="translate(-1,0)" fill="#fef3c7" />
              <ellipse cx="-3" cy="-2" rx="2.5" ry="1.5" fill="rgba(186,230,253,0.7)" transform="rotate(-30)" />
              <ellipse cx="-3" cy="2" rx="2.5" ry="1.5" fill="rgba(186,230,253,0.7)" transform="rotate(30)" />
            </g>
          ))}
          <ellipse cx="60" cy="50" rx="7" ry="5" fill="#f59e0b" stroke="#d97706" strokeWidth="1" />
          <text x="60" y="53" textAnchor="middle" fontSize="6" fill="white">♛</text>
        </svg>
      </div>
      <div className="grid grid-cols-2 gap-3 text-sm">
        <div className="bg-sage-50 rounded-xl p-3">
          <div className="text-xs text-gray-400 mb-1">Worker Traffic</div>
          <div className="font-semibold text-sage-700">—</div>
        </div>
        <div className="bg-honey-50 rounded-xl p-3">
          <div className="text-xs text-gray-400 mb-1">Queen Status</div>
          <div className="font-semibold text-honey-700">—</div>
        </div>
        <div className="bg-sky-50 rounded-xl p-3">
          <div className="text-xs text-gray-400 mb-1">Congestion</div>
          <div className="font-semibold text-sky-700">—</div>
        </div>
        <div className="bg-purple-50 rounded-xl p-3">
          <div className="text-xs text-gray-400 mb-1">Movement</div>
          <div className="font-semibold text-purple-700">—</div>
        </div>
      </div>
    </Card>
  )
}

function AdvisoryObservationsCard({
  observations, loading, error,
}: {
  observations: HiveObservationDto[]
  loading: boolean
  error: string | null
}) {
  return (
    <Card>
      <CardHeader>
        <div>
          <CardTitle>Advisory Bee Observations</CardTitle>
          <p className="mt-1 text-xs text-gray-400">
            Advisory only — never used to confirm harvests, quality, or blockchain records.
          </p>
        </div>
        <Brain size={18} className="text-honey-500" />
      </CardHeader>
      {error && <ErrorBanner message={error} />}
      {loading ? (
        <Skeleton className="h-32" />
      ) : observations.length === 0 ? (
        <EmptyState title="No observations available" description="No advisory bee activity observations have been recorded for this hive." />
      ) : (
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          {observations.slice(0, 8).map(observation => (
            <div key={observation.id} className="border rounded-xl p-4 bg-gray-50">
              <div className="flex flex-wrap items-center gap-2 mb-3">
                <span className="text-xs font-bold uppercase tracking-wide text-gray-600">
                  {observation.observation_type.replace(/_/g, ' ')}
                </span>
                {observation.is_sample && <SampleDataBadge />}
              </div>
              <div className="grid grid-cols-2 gap-2 text-xs">
                <div><span className="text-gray-400">Bee count</span><p className="font-semibold text-gray-800">{formatOrDash(observation.bee_count, value => String(value))}</p></div>
                <div><span className="text-gray-400">Queen</span><p className="font-semibold text-gray-800">{queenLabel(observation.queen_detected)}</p></div>
                <div><span className="text-gray-400">Confidence</span><p className="font-semibold text-gray-800">{formatOrDash(observation.confidence, value => `${Math.round(value * 100)}%`)}</p></div>
                <div><span className="text-gray-400">Observed</span><p className="font-semibold text-gray-800">{formatDateTime(observation.observed_at)}</p></div>
              </div>
              <div className="mt-3 text-xs text-gray-500">Model: {observation.model_version || 'unspecified'}</div>
              <div className={`mt-1 text-xs font-medium ${observation.is_sample ? 'text-violet-600' : 'text-sky-600'}`}>
                {observationLabel(observation)}
              </div>
            </div>
          ))}
        </div>
      )}
    </Card>
  )
}

export default function HiveDetailPage() {
  const { hiveId } = useParams<{ hiveId: string }>()
  const navigate = useNavigate()
  const toast = useToast()
  const { data: hive, loading: hiveLoading, error: hiveError } = useHive(hiveId, { refreshMs: 10_000 })
  const { data: reading, loading: readingLoading, error: readingError, reload: reloadReading } = useLatestReading(hiveId, { refreshMs: 10_000 })
  const { data: weightState, reload: reloadWeight } = useHiveWeight(hiveId)
  const [recalWeight, setRecalWeight] = useState('')
  const [recalReason, setRecalReason] = useState('')
  const [recalBusy, setRecalBusy] = useState(false)
  const [recalError, setRecalError] = useState<string | null>(null)
  const [recalNotice, setRecalNotice] = useState<string | null>(null)
  const [goalRefreshToken, setGoalRefreshToken] = useState(0)

  const [deviceBusy, setDeviceBusy] = useState(false)
  const [deviceMessage, setDeviceMessage] = useState<string | null>(null)
  const [deviceError, setDeviceError] = useState<string | null>(null)
  const { data: observations, loading: observationsLoading, error: observationsError } = useHiveObservations(hiveId)
  const { data: batches, error: batchesError } = useBatches()
  const { data: openings, error: openingsError } = useHiveOpenings(hiveId)

  const [liveReading, setLiveReading] = useState<SensorReading | null>(null)
  const handleRealtimeUpdate = useCallback((r: SensorReading) => setLiveReading(r), [])
  useRealtimeSensor(hiveId, handleRealtimeUpdate)

  const [deviceEvents, setDeviceEvents] = useState<DeviceEventDto[]>([])
  const [eventsLoading, setEventsLoading] = useState(false)
  const [eventsError, setEventsError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false
    let inFlight = false
    const deviceId = hive?.device_id
    if (!deviceId) { setDeviceEvents([]); setEventsError(null); setEventsLoading(false); return }
    const load = async () => {
      if (inFlight) return
      inFlight = true
      setEventsLoading(true)
      setEventsError(null)
      try {
        const res = await apiClient.get<DeviceEventsResponse>(`/api/devices/${encodeURIComponent(deviceId)}/history`, { limit: 20, offset: 0 })
        if (!cancelled) setDeviceEvents(res.events ?? [])
      } catch (err) {
        if (!cancelled) setEventsError(apiClient.errorMessage(err))
      } finally {
        inFlight = false
        if (!cancelled) setEventsLoading(false)
      }
    }
    load()
    const t = window.setInterval(load, 30000)
    return () => { cancelled = true; window.clearInterval(t) }
  }, [hive?.device_id, liveReading?.recorded_at])

  const currentReading = (liveReading ?? reading) as LiveReading | null
  const latestObservation = observations[0] ?? null
  const hiveBatches = hive ? batches.filter(batch => batch.source_hive_code === hive.hive_code) : []
  const metricsLoading = readingLoading || observationsLoading
  const hasMetricCards = Boolean(currentReading || latestObservation)

  if (hiveLoading) return (
    <div className="space-y-6">
      <Skeleton className="h-24" />
      <div className="grid grid-cols-4 gap-4"><Skeleton className="h-20" /><Skeleton className="h-20" /><Skeleton className="h-20" /><Skeleton className="h-20" /></div>
    </div>
  )

  if (!hive) return (
    <div className="space-y-4">
      {hiveError && <ErrorBanner message={hiveError} />}
      <EmptyState icon={<Hexagon size={48} />} title="Hive not found" description="This hive doesn't exist or isn't available to your account" />
    </div>
  )

  const statusVariant = (hive.status === 'healthy' ? 'healthy' : hive.status === 'warning' ? 'warning' : hive.status === 'critical' ? 'critical' : 'inactive') as 'healthy' | 'warning' | 'critical' | 'inactive'

  return (
    <div className="space-y-6">
      {[hiveError, readingError, openingsError, observationsError, batchesError]
        .filter((message): message is string => Boolean(message))
        .map((message, index) => <ErrorBanner key={index} message={message} />)}

      {weightState?.max_capacity_kg != null && currentReading?.weight != null
        && currentReading.weight > weightState.max_capacity_kg && (
        <ErrorBanner
          message={`Warning: the latest hive weight (${currentReading.weight.toFixed(1)} kg) exceeds the configured maximum capacity of ${weightState.max_capacity_kg.toFixed(1)} kg. Verify or recalibrate the sensor reading.`}
        />
      )}

      <div>
        <button onClick={() => navigate('/hives')} className="flex items-center gap-2 text-sm text-gray-500 hover:text-honey-600 mb-4 transition-colors">
          <ArrowLeft size={16} /> Back to Hives
        </button>
        <PageHeader
          title={hive.hive_code}
          description={`${hive.name} · ${hive.apiary?.name}`}
          badge={
            <div className="flex items-center gap-2">
              {hive.is_sample && <SampleDataBadge />}
              <Badge variant={statusVariant} className="capitalize">{hive.status}</Badge>
            </div>
          }
          actions={
            <>
              <Button variant="secondary" size="sm" onClick={() => navigate(`/batches?hive=${hive.id}`)}>
                <Package size={14} /> View Batches
              </Button>
              <Button variant="secondary" size="sm" onClick={() => navigate('/analytics/sensors')}>
                <BarChart2 size={14} /> Analytics
              </Button>
            </>
          }
        />
        <div className="flex items-center gap-4 text-sm text-gray-500">
          <span className="flex items-center gap-1"><MapPin size={14} />{hive.location || '—'}</span>
          {hive.installed_at && <span className="flex items-center gap-1"><Calendar size={14} />Installed {formatDate(hive.installed_at)}</span>}
          {liveReading && <span className="flex items-center gap-1 text-sage-600 font-medium animate-pulse">⚡ Live data</span>}
        </div>
      </div>

      <div className="grid grid-cols-2 sm:grid-cols-4 gap-4">
        {metricsLoading ? (
          [...Array(4)].map((_, i) => <Skeleton key={i} className="h-24" />)
        ) : hasMetricCards ? (
          <>
            <Card className="text-center">
              <div className="w-10 h-10 bg-honey-100 rounded-xl flex items-center justify-center mx-auto mb-2"><Thermometer size={20} className="text-honey-600" /></div>
              <div className="text-2xl font-display font-bold text-honey-700">{formatOrDash(currentReading?.temperature, formatTemp)}</div>
              <div className="text-xs text-gray-400 mt-1">Temperature</div>
            </Card>
            <Card className="text-center">
              <div className="w-10 h-10 bg-sky-100 rounded-xl flex items-center justify-center mx-auto mb-2"><Droplets size={20} className="text-sky-600" /></div>
              <div className="text-2xl font-display font-bold text-sky-700">{formatOrDash(currentReading?.humidity, formatHumidity)}</div>
              <div className="text-xs text-gray-400 mt-1">Humidity</div>
            </Card>
            <Card className="text-center">
              <div className="w-10 h-10 bg-sage-100 rounded-xl flex items-center justify-center mx-auto mb-2"><Scale size={20} className="text-sage-600" /></div>
              <div className="text-2xl font-display font-bold text-sage-700">{formatOrDash(currentReading?.weight, formatWeight)}</div>
              <div className="text-xs text-gray-400 mt-1">Hive Weight</div>
            </Card>
            <Card className="text-center">
              <div className="w-10 h-10 bg-purple-100 rounded-xl flex items-center justify-center mx-auto mb-2"><Activity size={20} className="text-purple-600" /></div>
              <div className="text-2xl font-display font-bold text-purple-700">
                {formatOrDash(latestObservation?.bee_count, value => String(value))}
              </div>
              <div className="text-xs text-gray-400 mt-1">Bee count (advisory)</div>
              <div className={`mt-1 text-[11px] ${latestObservation?.is_sample ? 'text-violet-600' : 'text-sky-600'}`}>
                {latestObservation ? observationLabel(latestObservation) : 'No observations'}
              </div>
            </Card>
          </>
        ) : (
          <div className="col-span-4">
            <EmptyState title="No sensor readings available" description="No sensor data or advisory observations have been recorded for this hive yet." />
          </div>
        )}
      </div>
      <Card className="p-4">
        <div className="flex items-start justify-between gap-4">
          <div>
            <div className="text-xs text-gray-400">Device connection (server-observed)</div>
            <div className="mt-2 flex flex-wrap items-center gap-2">
              <span className={`inline-flex items-center rounded-full px-2.5 py-1 text-xs font-medium ${!hive.device_id ? 'bg-gray-100 text-gray-600' : hive.device_status === 'connected' ? 'bg-sage-100 text-sage-700' : hive.device_status === 'awaiting_first_communication' ? 'bg-amber-100 text-amber-700' : hive.device_status === 'provisioning' ? 'bg-sky-100 text-sky-700' : hive.device_status === 'stale' ? 'bg-amber-100 text-amber-700' : hive.device_status === 'revoked' ? 'bg-red-100 text-red-700' : 'bg-gray-100 text-gray-700'}`}>
                {!hive.device_id ? 'No sensor connected' : hive.device_status === 'connected' ? 'Connected' : hive.device_status === 'awaiting_first_communication' ? 'Awaiting first communication' : hive.device_status === 'provisioning' ? 'Provisioning / waiting for sensor to connect' : hive.device_status === 'stale' ? 'Connected (no recent data)' : hive.device_status === 'disconnected' ? 'Disconnected' : hive.device_status === 'revoked' ? 'Revoked' : 'Unknown'}
              </span>
              {hive.last_seen_at && <span className="text-xs text-gray-400">Last seen: {timeAgo(hive.last_seen_at)}</span>}
            </div>
            <div className="mt-2 grid gap-1 text-xs text-gray-500 sm:grid-cols-2">
              <p>Last seen: {hive.last_seen_at ? `${timeAgo(hive.last_seen_at)} (${formatDateTime(hive.last_seen_at)})` : 'Never'}</p>
              <p>Last telemetry: {hive.last_telemetry_at ? `${timeAgo(hive.last_telemetry_at)} (${formatDateTime(hive.last_telemetry_at)})` : 'Never'}</p>
              <p>Last heartbeat: {hive.last_heartbeat_at ? `${timeAgo(hive.last_heartbeat_at)} (${formatDateTime(hive.last_heartbeat_at)})` : 'Never'}</p>
              <p>Provisioning: {hive.device_status === 'provisioning' ? 'Assigned, waiting for sensor to collect its token' : hive.device_status === 'awaiting_first_communication' ? 'Claimed/token issued, waiting for first device contact' : hive.device_status === 'connected' ? 'Provisioned' : hive.device_id ? 'Provisioned/registered' : 'Not registered'}</p>
            </div>
            {currentReading && <p className="mt-2 text-xs text-gray-400">Last reading: {timeAgo(currentReading.recorded_at)} | {formatDateTime(currentReading.recorded_at)} | {readingSourceLabel(currentReading.source)}{hive.is_sample && currentReading.source !== 'raw' ? ' | Sample data' : ''}</p>}
            {!currentReading && hive.device_status === 'awaiting_first_communication' && <p className="mt-2 text-xs text-amber-700">Device was claimed but has not sent an authenticated heartbeat/telemetry yet. Keep ESP32 powered on and online.</p>}
            {hive.device_status === 'disconnected' && <p className="mt-2 text-xs text-red-600">No recent server communication. Check ESP32 power, Wi-Fi, backend reachability, or device token.</p>}
            {deviceMessage && <p className="mt-2 text-xs text-sage-700">{deviceMessage}</p>}
            {deviceError && <p className="mt-2 text-xs text-red-600">{deviceError}</p>}
          </div>
          {hive.device_id && (
            <Button variant="secondary" size="sm" disabled={deviceBusy} onClick={async () => {
              const confirmed = window.confirm('Remove this sensor from the hive? This will revoke device access and disconnect it. You can provision it again later.');
              if (!confirmed) return;
              setDeviceError(null); setDeviceMessage(null); setDeviceBusy(true);
              try {
                await apiClient.del(`/api/devices/${encodeURIComponent(hive.device_id!)}`);
                setDeviceMessage('Sensor removed. You can provision the device again.');
                toast.success('Sensor removed', 'Device access was revoked. You can provision it again later.');
                window.setTimeout(() => window.location.assign('/hives'), 600);
              } catch (err) {
                const message = apiClient.errorMessage(err);
                setDeviceError(message);
                toast.error('Unable to remove sensor', message);
              } finally { setDeviceBusy(false); }
            }}>
              {deviceBusy ? 'Removing...' : 'Remove sensor'}
            </Button>
          )}
        </div>
      </Card>

      <HarvestGoalCard hive={hive} refreshToken={goalRefreshToken} />

      <Card>
        <CardHeader>
          <CardTitle>Hive Weight Management</CardTitle>
          <Scale size={18} className="text-honey-500" />
        </CardHeader>
        {weightState ? (
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-sm mb-4">
            <div className="bg-gray-50 rounded-xl p-3">
              <div className="text-xs text-gray-400">Max capacity</div>
              <div className="font-semibold text-gray-800">{weightState.max_capacity_kg != null ? `${weightState.max_capacity_kg.toFixed(1)} kg` : 'Not set'}</div>
            </div>
            <div className="bg-gray-50 rounded-xl p-3">
              <div className="text-xs text-gray-400">Current weight</div>
              <div className="font-semibold text-gray-800">{weightState.current_weight_kg != null ? `${weightState.current_weight_kg.toFixed(1)} kg` : 'Unknown'}</div>
            </div>
            <div className="bg-gray-50 rounded-xl p-3">
              <div className="text-xs text-gray-400">Baseline</div>
              <div className="font-semibold text-gray-800">{weightState.baseline_weight_kg != null ? `${weightState.baseline_weight_kg.toFixed(1)} kg` : 'Unknown'}</div>
            </div>
            <div className="bg-gray-50 rounded-xl p-3">
              <div className="text-xs text-gray-400">Harvested total</div>
              <div className="font-semibold text-gray-800">{weightState.harvested_weight_kg != null ? `${weightState.harvested_weight_kg.toFixed(1)} kg` : '0.0 kg'}</div>
            </div>
          </div>
        ) : (
          <p className="text-sm text-gray-400 mb-4">Weight state is not available yet.</p>
        )}
        {weightState?.weight_source && (
          <p className="mb-3 text-xs text-gray-400">
            Weight source: {readingSourceLabel(weightState.weight_source)}
            {weightState.weight_updated_at ? ` | updated ${formatDateTime(weightState.weight_updated_at)}` : ''}
          </p>
        )}
        {weightState?.max_capacity_kg != null && weightState.current_weight_kg != null
          && weightState.current_weight_kg > weightState.max_capacity_kg && (
          <p className="mb-4 text-sm font-medium text-red-600">
            Warning: current weight exceeds configured capacity. Verify or recalibrate the sensor reading.
          </p>
        )}
        {recalError && <ErrorBanner message={recalError} />}
        {recalNotice && <p className="mb-3 text-sm font-medium text-sage-700">{recalNotice}</p>}
        <div className="grid gap-3 sm:grid-cols-3">
          <label className="text-xs text-gray-500">
            Recalibrated weight (kg)
            <Input type="number" min="0" step="0.1" value={recalWeight} onChange={e => setRecalWeight(e.target.value)} aria-label="Recalibrated weight in kilograms" />
          </label>
          <label className="text-xs text-gray-500 sm:col-span-2">
            Reason
            <Input value={recalReason} onChange={e => setRecalReason(e.target.value)} placeholder="e.g. sensor recalibration" aria-label="Recalibration reason" />
          </label>
        </div>
        <Button
          className="mt-3"
          size="sm"
          disabled={recalBusy || recalWeight.trim() === ''}
          onClick={async () => {
            setRecalBusy(true)
            setRecalError(null)
            setRecalNotice(null)
            try {
              await recalibrateHiveWeight(hive.id, Number(recalWeight), recalReason.trim() || undefined)
              setRecalNotice('Hive weight recalibrated.')
              toast.success('Hive weight recalibrated', 'The latest weight and harvest goal progress were refreshed.')
              setRecalWeight('')
              setRecalReason('')
              // Drop any realtime sensor override so the recalibrated weight is shown immediately,
              // then refresh weight state, latest reading and harvest-goal progress together.
              setLiveReading(null)
              reloadWeight()
              reloadReading()
              setGoalRefreshToken(token => token + 1)
            } catch (err) {
              const message = apiClient.errorMessage(err)
              setRecalError(message)
              toast.error('Unable to recalibrate weight', message)
            } finally {
              setRecalBusy(false)
            }
          }}
        >
          Recalibrate weight
        </Button>
      </Card>

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <div className="lg:col-span-2">
          <SensorChart hiveId={hive.id} />
        </div>
        <div>
          <QueenExcluder />
        </div>
      </div>

      <AdvisoryObservationsCard
        observations={observations}
        loading={observationsLoading}
        error={observationsError}
      />

      <Card>
        <CardHeader>
          <CardTitle>Device History</CardTitle>
          <Activity size={18} className="text-honey-500" />
        </CardHeader>
        {eventsLoading && deviceEvents.length === 0 && <p className="text-sm text-gray-400">Loading device history...</p>}
        {eventsError && <p className="text-sm text-red-600">{eventsError}</p>}
        {!eventsLoading && !eventsError && deviceEvents.length === 0 && <p className="text-sm text-gray-400">No device history yet. Events appear after provisioning, heartbeats, telemetry, or connectivity changes.</p>}
        {deviceEvents.length > 0 && (
          <div className="space-y-2">
            {deviceEvents.map(ev => (
              <div key={ev.id} className="flex items-start justify-between gap-3 rounded-xl bg-gray-50 p-3 text-sm">
                <div>
                  <div className="flex items-center gap-2">
                    <span className={`inline-flex rounded-full px-2 py-0.5 text-[11px] font-medium ${ev.severity === 'error' ? 'bg-red-100 text-red-700' : ev.severity === 'warning' ? 'bg-amber-100 text-amber-700' : 'bg-sage-100 text-sage-700'}`}>{ev.severity}</span>
                    <span className="font-medium text-gray-800">{ev.event_type.replace(/_/g, ' ')}</span>
                    <span className="text-[11px] text-gray-400">{ev.source}</span>
                  </div>
                  <p className="mt-1 text-xs text-gray-600">{ev.message || 'No description'}</p>
                </div>
                <div className="shrink-0 text-right text-xs text-gray-400">
                  <div>{timeAgo(ev.recorded_at || ev.event_time || '')}</div>
                  <div>{formatDateTime(ev.recorded_at || ev.event_time || new Date().toISOString())}</div>
                </div>
              </div>
            ))}
          </div>
        )}
      </Card>

      {openings.length > 0 && (
        <Card>
          <CardHeader>
            <CardTitle>Recent Openings</CardTitle>
            <DoorOpen size={18} className="text-honey-500" />
          </CardHeader>
          <div className="space-y-2">
            {openings.slice(0, 5).map(o => (
              <div key={o.id} className="flex items-center justify-between p-3 bg-gray-50 rounded-xl text-sm">
                <div>
                  <span className="font-medium text-gray-800">{o.reason}</span>
                  <span className="text-gray-400 ml-2 text-xs">{timeAgo(o.opened_at)}</span>
                </div>
                <span className="text-gray-500 text-xs">{o.duration_minutes ? `${o.duration_minutes} min` : 'Open'}</span>
              </div>
            ))}
          </div>
        </Card>
      )}

      <Card>
        <CardHeader>
          <CardTitle>Honey Batches ({hiveBatches.length})</CardTitle>
          <Package size={18} className="text-honey-500" />
        </CardHeader>
        {hiveBatches.length === 0 ? (
          <EmptyState title="No batches for this hive" description="Confirmed honey batches from this hive will appear here." />
        ) : (
          <div className="space-y-2">
            {hiveBatches.map(batch => (
              <div
                key={batch.id}
                className="flex items-center justify-between p-3 bg-gray-50 rounded-xl hover:bg-honey-50 cursor-pointer transition-colors"
                onClick={() => navigate(`/batches/${batch.id}`)}
              >
                <div className="flex items-center gap-2">
                  <span className="font-semibold text-gray-800">{batch.batch_code}</span>
                  {batch.is_sample && <SampleDataBadge />}
                  <span className="text-gray-400 ml-2 text-xs">{formatDate(batch.harvest_date ?? batch.created_at)}</span>
                </div>
                <div className="flex items-center gap-2">
                  <span className="text-sm text-gray-600">{formatOrDash(batch.total_quantity_kg, formatWeight)}</span>
                  <Badge variant="default">{statusLabel(batch.status)}</Badge>
                </div>
              </div>
            ))}
          </div>
        )}
      </Card>
    </div>
  )
}




