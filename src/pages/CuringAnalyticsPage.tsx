import React, { useState } from 'react'
import { useHives, useBatches, useSensorReadings } from '@/hooks/useData'
import {
  Card, CardHeader, CardTitle, Badge, Select, PageHeader, EmptyState, SampleDataBadge,
} from '@/components/ui'
import { formatOrDash, formatWeight } from '@/lib/utils'
import {
  ResponsiveContainer, AreaChart, Area, XAxis, YAxis, Tooltip as ReTooltip, CartesianGrid,
} from 'recharts'
import { Droplets, Scale, Thermometer, Brain } from 'lucide-react'

function CuringProgressBar({ value, max = 100 }: { value: number; max?: number }) {
  const pct = Math.min((value / max) * 100, 100)
  return (
    <div className="w-full bg-gray-100 rounded-full h-3">
      <div
        className="h-3 rounded-full bg-gradient-to-r from-honey-400 to-honey-600 transition-all duration-500"
        style={{ width: `${pct}%` }}
      />
    </div>
  )
}

function statusLabel(value?: string | null, fallback = 'Pending'): string {
  if (!value) return fallback
  return value.replace(/_/g, ' ').replace(/\b\w/g, character => character.toUpperCase())
}

export default function CuringAnalyticsPage() {
  const { data: hives } = useHives()
  const { data: batches } = useBatches()
  const [selectedHive, setSelectedHive] = useState('')
  const hiveId = selectedHive || hives[0]?.id || ''
  const { data: readings } = useSensorReadings(hiveId, 30)

  const selectedHiveRecord = hives.find(hive => hive.id === hiveId)
  const hiveBatches = batches.filter(batch =>
    Boolean(batch.source_hive_code) && batch.source_hive_code === selectedHiveRecord?.hive_code,
  )
  const activeBatch = hiveBatches[0]

  // Compute curing progress only from real humidity readings.
  const humidity = readings
    .map(r => r.humidity)
    .filter((value): value is number => typeof value === 'number' && Number.isFinite(value))
  const initialHum = humidity.length > 0 ? humidity[0] : null
  const currentHum = humidity.length > 0 ? humidity[humidity.length - 1] : null
  const targetHum = 60
  const curingPct = initialHum !== null && currentHum !== null && initialHum !== targetHum
    ? Math.min(Math.max(((initialHum - currentHum) / (initialHum - targetHum)) * 100, 0), 100)
    : null

  const data = readings.slice(-30).map(r => ({
    time: new Date(r.recorded_at).toLocaleDateString('en-AU', { month: 'short', day: 'numeric' }),
    humidity: r.humidity,
    weight: r.weight,
    temperature: r.temperature,
  }))

  return (
    <div className="space-y-6">
      <PageHeader title="Curing Analytics" description="Track honey curing progress and weight trends" />

      <div className="flex items-center gap-3">
        <Select value={hiveId} onChange={e => setSelectedHive(e.target.value)}>
          {hives.map(h => <option key={h.id} value={h.id}>{h.hive_code} – {h.name}</option>)}
        </Select>
        {activeBatch && (
          <Badge variant="warning">{activeBatch.batch_code} – {statusLabel(activeBatch.status)}</Badge>
        )}
      </div>

      {readings.length === 0 && (
        <div className="rounded-xl border border-amber-200 bg-amber-50 p-3 text-sm text-amber-700">
          No telemetry is available for this hive and time range. Curing values below are unavailable rather than estimated.
        </div>
      )}

      {/* Curing progress */}
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
        <Card>
          <CardHeader><CardTitle>Curing Progress</CardTitle></CardHeader>
          <div className="space-y-3">
            <div className="text-3xl font-display font-bold text-honey-600">{curingPct === null ? '—' : `${curingPct.toFixed(0)}%`}</div>
            {curingPct === null ? (
              <div className="text-xs text-gray-400">No humidity readings available</div>
            ) : (
              <>
                <CuringProgressBar value={curingPct} />
                <div className="text-xs text-gray-400">Based on humidity reduction from {initialHum!.toFixed(0)}% → {targetHum}% target</div>
              </>
            )}
          </div>
        </Card>

        <Card>
          <CardHeader><CardTitle>Current Moisture</CardTitle></CardHeader>
          <div className="space-y-2">
            <div className="text-3xl font-display font-bold text-sky-600">{currentHum === null ? '—' : `${currentHum.toFixed(0)}%`}</div>
            <div className="text-xs text-gray-400">Hive humidity</div>
            {currentHum !== null && (
              <div className={`text-xs font-medium px-2 py-1 rounded-full inline-block ${currentHum <= 68 ? 'bg-sage-100 text-sage-700' : 'bg-amber-100 text-amber-700'}`}>
                {currentHum <= 68 ? '✓ On track' : '⚠ Monitor closely'}
              </div>
            )}
          </div>
        </Card>

        <Card>
          <CardHeader><CardTitle>Capping Status</CardTitle></CardHeader>
          <div className="space-y-2">
            <div className="text-2xl font-display font-bold text-sage-600">
              {curingPct === null ? '—' : curingPct >= 80 ? '✓ Partial' : '⏳ Progressing'}
            </div>
            <div className="text-xs text-gray-400">
              {curingPct === null
                ? 'No estimate without telemetry'
                : `Estimated harvest in ${curingPct >= 90 ? '3–5' : curingPct >= 70 ? '7–10' : '14+'} days`}
            </div>
          </div>
        </Card>
      </div>

      {/* AI Insight */}
      <div className="border rounded-xl p-4 flex items-start gap-3 bg-gray-50 border-gray-200 text-gray-600">
        <Brain size={20} className="shrink-0 mt-0.5" />
        <div>
          <div className="font-semibold text-sm mb-1">AI Curing Analysis — pending migration</div>
          <p className="text-sm">No validated model output is available. Curing values above are derived only from real sensor readings.</p>
        </div>
      </div>

      {/* Charts */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <Card>
          <CardHeader><CardTitle>Humidity Trend (30 days)</CardTitle><Droplets size={18} className="text-sky-500" /></CardHeader>
          <ResponsiveContainer width="100%" height={180}>
            <AreaChart data={data} margin={{ top: 5, right: 10, left: -20, bottom: 5 }}>
              <defs>
                <linearGradient id="humGradC" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="5%" stopColor="#0ea5e9" stopOpacity={0.3} />
                  <stop offset="95%" stopColor="#0ea5e9" stopOpacity={0} />
                </linearGradient>
              </defs>
              <CartesianGrid strokeDasharray="3 3" stroke="#f3f4f6" />
              <XAxis dataKey="time" tick={{ fontSize: 10 }} interval={5} />
              <YAxis tick={{ fontSize: 10 }} domain={[55, 80]} />
              <ReTooltip contentStyle={{ fontSize: 12, borderRadius: 12 }} formatter={(v: unknown) => [`${String(v ?? '')}%`, 'Humidity']} />
              <Area type="monotone" dataKey="humidity" stroke="#0ea5e9" strokeWidth={2} fill="url(#humGradC)" dot={false} />
            </AreaChart>
          </ResponsiveContainer>
        </Card>

        <Card>
          <CardHeader><CardTitle>Weight Trend (30 days)</CardTitle><Scale size={18} className="text-sage-500" /></CardHeader>
          <ResponsiveContainer width="100%" height={180}>
            <AreaChart data={data} margin={{ top: 5, right: 10, left: -20, bottom: 5 }}>
              <defs>
                <linearGradient id="wGradC" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="5%" stopColor="#22c55e" stopOpacity={0.3} />
                  <stop offset="95%" stopColor="#22c55e" stopOpacity={0} />
                </linearGradient>
              </defs>
              <CartesianGrid strokeDasharray="3 3" stroke="#f3f4f6" />
              <XAxis dataKey="time" tick={{ fontSize: 10 }} interval={5} />
              <YAxis tick={{ fontSize: 10 }} domain={['auto', 'auto']} />
              <ReTooltip contentStyle={{ fontSize: 12, borderRadius: 12 }} formatter={(v: unknown) => [`${String(v ?? '')} kg`, 'Weight']} />
              <Area type="monotone" dataKey="weight" stroke="#22c55e" strokeWidth={2} fill="url(#wGradC)" dot={false} />
            </AreaChart>
          </ResponsiveContainer>
        </Card>

        <Card>
          <CardHeader><CardTitle>Temperature Trend (30 days)</CardTitle><Thermometer size={18} className="text-honey-500" /></CardHeader>
          <ResponsiveContainer width="100%" height={180}>
            <AreaChart data={data} margin={{ top: 5, right: 10, left: -20, bottom: 5 }}>
              <defs>
                <linearGradient id="tGradC" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="5%" stopColor="#f59e0b" stopOpacity={0.3} />
                  <stop offset="95%" stopColor="#f59e0b" stopOpacity={0} />
                </linearGradient>
              </defs>
              <CartesianGrid strokeDasharray="3 3" stroke="#f3f4f6" />
              <XAxis dataKey="time" tick={{ fontSize: 10 }} interval={5} />
              <YAxis tick={{ fontSize: 10 }} domain={['auto', 'auto']} />
              <ReTooltip contentStyle={{ fontSize: 12, borderRadius: 12 }} formatter={(v: unknown) => [`${String(v ?? '')}°C`, 'Temperature']} />
              <Area type="monotone" dataKey="temperature" stroke="#f59e0b" strokeWidth={2} fill="url(#tGradC)" dot={false} />
            </AreaChart>
          </ResponsiveContainer>
        </Card>

        {/* Batch list */}
        <Card>
          <CardHeader><CardTitle>Batches from This Hive</CardTitle></CardHeader>
          {hiveBatches.length === 0 ? (
            <EmptyState title="No batches" />
          ) : (
            <div className="space-y-2">
              {hiveBatches.map(batch => (
                <div key={batch.id} className="flex items-center justify-between p-3 bg-gray-50 rounded-xl text-sm">
                  <span className="flex items-center gap-2 font-semibold text-gray-800">
                    {batch.batch_code}
                    {batch.is_sample && <SampleDataBadge />}
                  </span>
                  <div className="flex gap-2 items-center">
                    <span className="text-gray-500">{formatOrDash(batch.total_quantity_kg, formatWeight)}</span>
                    <Badge variant="warning">{statusLabel(batch.status)}</Badge>
                  </div>
                </div>
              ))}
            </div>
          )}
        </Card>
      </div>

      <div className="bg-amber-50 border border-amber-200 rounded-xl p-4 text-sm text-amber-700">
        <strong>⚠ Note:</strong> Curing analytics are derived from IoT sensor data (humidity, weight, temperature). They do not represent direct moisture measurement of extracted honey. Laboratory verification confirms final moisture content.
      </div>
    </div>
  )
}
