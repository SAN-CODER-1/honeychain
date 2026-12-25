import React, { useState } from 'react'
import { useHives, useSensorReadings, readingSourceLabel } from '@/hooks/useData'
import type { Hive } from '@/lib/supabase'
import {
  Card, CardHeader, CardTitle, Select, PageHeader, EmptyState,
  Skeleton, ErrorBanner, NoDataSourceLabel,
} from '@/components/ui'
import { formatDateTime, timeAgo } from '@/lib/utils'
import {
  ResponsiveContainer, AreaChart, Area, LineChart, Line, XAxis, YAxis,
  Tooltip as ReTooltip, CartesianGrid, Legend,
} from 'recharts'

const TIME_FILTERS = [
  { label: '24 Hours', days: 1 },
  { label: '7 Days',   days: 7 },
  { label: '30 Days',  days: 30 },
]

type MetricKey = 'temperature' | 'humidity' | 'weight' | 'activity'

function SensorPanel({ hiveId, days }: { hiveId: string; days: number }) {
  const { data: readings, loading, error } = useSensorReadings(hiveId, days)
  const latest = readings[readings.length - 1]

  if (error) return <ErrorBanner message={error} />
  if (loading) return (
    <div className="space-y-6">
      <Skeleton className="h-72" />
      <Skeleton className="h-56" />
    </div>
  )
  if (readings.length === 0) {
    return <EmptyState title="No data in range" description="No readings were received for this hive and time range" />
  }

  const data = readings.map(r => ({
    time: days === 1
      ? new Date(r.recorded_at).toLocaleTimeString('en-AU', { hour: '2-digit', minute: '2-digit' })
      : new Date(r.recorded_at).toLocaleDateString('en-AU', { month: 'short', day: 'numeric' }),
    temperature: r.temperature,
    humidity: r.humidity,
    weight: r.weight,
    activity: r.bee_activity,
  }))

  const stats = (key: MetricKey) => {
    const vals = data.map(d => d[key]).filter((v): v is number => typeof v === 'number' && Number.isFinite(v))
    if (vals.length === 0) return { current: '—', avg: '—', min: '—', max: '—' }
    return {
      current: vals[vals.length - 1].toFixed(1),
      avg: (vals.reduce((a, b) => a + b, 0) / vals.length).toFixed(1),
      min: Math.min(...vals).toFixed(1),
      max: Math.max(...vals).toFixed(1),
    }
  }

  const interval = Math.max(1, Math.floor(data.length / 12))
  const weightLabel = (value: string) => value === '—' ? '—' : `${value} kg`

  return (
    <div className="space-y-6">
      {latest && (
        <p className="text-xs text-gray-400">
          Latest reading {formatDateTime(latest.recorded_at)} ({timeAgo(latest.recorded_at)}) · {readingSourceLabel(latest.source)}
        </p>
      )}

      {/* Temp + Humidity combined */}
      <Card>
        <CardHeader>
          <CardTitle>Temperature & Humidity</CardTitle>
        </CardHeader>
        <div className="grid grid-cols-2 gap-4 mb-4">
          {[
            { label: 'Temperature', key: 'temperature' as const, unit: '°C', color: 'honey', ...stats('temperature') },
            { label: 'Humidity',    key: 'humidity' as const,    unit: '%',  color: 'sky',   ...stats('humidity') },
          ].map(m => (
            <div key={m.key} className={`bg-${m.color}-50 rounded-xl p-4`}>
              <div className="text-xs text-gray-400 mb-2">{m.label}</div>
              <div className="grid grid-cols-4 gap-2 text-center text-xs">
                {[['Current', m.current], ['Avg', m.avg], ['Min', m.min], ['Max', m.max]].map(([l, v]) => (
                  <div key={l}>
                    <div className="text-gray-400">{l}</div>
                    <div className="font-bold text-gray-800">{v}{v === '—' ? '' : m.unit}</div>
                  </div>
                ))}
              </div>
            </div>
          ))}
        </div>
        <ResponsiveContainer width="100%" height={220}>
          <LineChart data={data} margin={{ top: 5, right: 10, left: -15, bottom: 5 }}>
            <CartesianGrid strokeDasharray="3 3" stroke="#f3f4f6" />
            <XAxis dataKey="time" tick={{ fontSize: 10 }} interval={interval} />
            <YAxis yAxisId="temp" tick={{ fontSize: 10 }} domain={['auto', 'auto']} />
            <YAxis yAxisId="hum" orientation="right" tick={{ fontSize: 10 }} domain={['auto', 'auto']} />
            <ReTooltip contentStyle={{ fontSize: 12, borderRadius: 12 }} />
            <Legend wrapperStyle={{ fontSize: 12 }} />
            <Line yAxisId="temp" type="monotone" dataKey="temperature" stroke="#f59e0b" strokeWidth={2} dot={false} name="Temp (°C)" connectNulls={false} />
            <Line yAxisId="hum" type="monotone" dataKey="humidity" stroke="#0ea5e9" strokeWidth={2} dot={false} name="Humidity (%)" connectNulls={false} />
          </LineChart>
        </ResponsiveContainer>
      </Card>

      {/* Weight */}
      <Card>
        <CardHeader>
          <CardTitle>Hive Weight</CardTitle>
          <div className="text-sm text-sage-700 font-semibold">{weightLabel(stats('weight').current)} (current)</div>
        </CardHeader>
        <div className="grid grid-cols-4 gap-3 mb-4">
          {[['Current', weightLabel(stats('weight').current)], ['Average', weightLabel(stats('weight').avg)], ['Min', weightLabel(stats('weight').min)], ['Max', weightLabel(stats('weight').max)]].map(([l, v]) => (
            <div key={l} className="bg-sage-50 rounded-xl p-3 text-center">
              <div className="text-xs text-gray-400">{l}</div>
              <div className="font-bold text-sage-700 text-sm">{v}</div>
            </div>
          ))}
        </div>
        <ResponsiveContainer width="100%" height={160}>
          <AreaChart data={data} margin={{ top: 5, right: 10, left: -15, bottom: 5 }}>
            <defs>
              <linearGradient id="weightGrad2" x1="0" y1="0" x2="0" y2="1">
                <stop offset="5%" stopColor="#22c55e" stopOpacity={0.3} />
                <stop offset="95%" stopColor="#22c55e" stopOpacity={0} />
              </linearGradient>
            </defs>
            <CartesianGrid strokeDasharray="3 3" stroke="#f3f4f6" />
            <XAxis dataKey="time" tick={{ fontSize: 10 }} interval={interval} />
            <YAxis tick={{ fontSize: 10 }} domain={['auto', 'auto']} />
            <ReTooltip contentStyle={{ fontSize: 12, borderRadius: 12 }} formatter={(v: unknown) => [`${String(v ?? '')} kg`, 'Weight']} />
            <Area type="monotone" dataKey="weight" stroke="#22c55e" strokeWidth={2} fill="url(#weightGrad2)" dot={false} connectNulls={false} />
          </AreaChart>
        </ResponsiveContainer>
      </Card>

      {/* Bee activity has no live producer; never chart a generated value. */}
      <Card>
        <CardHeader>
          <CardTitle>Bee Activity</CardTitle>
        </CardHeader>
        <p className="flex items-center gap-2 text-sm text-gray-500">
          <NoDataSourceLabel /> No producer is configured for this signal.
        </p>
      </Card>
    </div>
  )
}

export default function SensorAnalyticsPage() {
  const { data: hives, loading: hivesLoading, error: hivesError } = useHives()
  const [selectedHive, setSelectedHive] = useState<string>('')
  const [days, setDays] = useState(7)

  const hiveId = selectedHive || (hives[0]?.id ?? '')

  return (
    <div className="space-y-6">
      <PageHeader
        title="Sensor Analytics"
        description="Interactive sensor data visualization for all hives"
      />

      {hivesError && <ErrorBanner message={hivesError} />}

      {hivesLoading ? (
        <Skeleton className="h-12 w-full max-w-xl" />
      ) : (
        <div className="flex flex-wrap gap-3 items-center">
          <Select value={hiveId} onChange={e => setSelectedHive(e.target.value)}>
            {hives.map((h: Hive) => <option key={h.id} value={h.id}>{h.hive_code} – {h.name}</option>)}
          </Select>
          <div className="flex gap-1">
            {TIME_FILTERS.map(f => (
              <button
                key={f.days}
                onClick={() => setDays(f.days)}
                className={`px-4 py-2 rounded-xl text-sm font-medium transition-all border ${days === f.days ? 'bg-honey-500 text-white border-honey-500' : 'bg-white text-gray-600 border-gray-200 hover:bg-honey-50'}`}
              >
                {f.label}
              </button>
            ))}
          </div>
        </div>
      )}

      {hivesLoading ? (
        <div className="space-y-6">
          <Skeleton className="h-72" />
          <Skeleton className="h-56" />
        </div>
      ) : hiveId ? (
        <SensorPanel hiveId={hiveId} days={days} />
      ) : (
        <EmptyState title="No hives available" />
      )}
    </div>
  )
}
