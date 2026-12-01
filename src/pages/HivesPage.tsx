import React, { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Plus, Search, Hexagon, Radio, Link2 } from 'lucide-react'
import { useHives, useLatestReading } from '@/hooks/useData'
import { claimDevice, useDiscoveredDevices } from '@/hooks/useDeviceProvisioning'
import {
  Card, Badge, Button, Input, Select, PageHeader, Skeleton, EmptyState,
  StatusDot, ErrorBanner, NoDataSourceLabel, SampleDataBadge,
} from '@/components/ui'
import { formatTemp, formatHumidity, formatWeight, formatOrDash, timeAgo } from '@/lib/utils'
import { errorMessage } from '@/lib/apiClient'
import type { Hive } from '@/lib/supabase'
import type { DiscoveredDeviceDto } from '@/types/api'

function HiveSensorRow({ hiveId }: { hiveId: string }) {
  const { data: reading, error } = useLatestReading(hiveId)

  if (error) return <div role="alert" className="mt-3 rounded-lg bg-red-50 px-2 py-1 text-xs text-red-700">Reading unavailable: {error}</div>
  if (!reading) return (
    <div className="grid grid-cols-4 gap-2 mt-3">
      {[...Array(4)].map((_, i) => <div key={i} className="text-center p-2 bg-gray-50 rounded-lg text-xs text-gray-400">—</div>)}
    </div>
  )
  return (
    <div className="grid grid-cols-4 gap-2 mt-3">
      <div className="text-center p-2 bg-honey-50 rounded-lg">
        <div className="text-xs text-gray-400">Temp</div>
        <div className="text-sm font-bold text-honey-700">{formatOrDash(reading.temperature, formatTemp)}</div>
      </div>
      <div className="text-center p-2 bg-sky-50 rounded-lg">
        <div className="text-xs text-gray-400">Hum</div>
        <div className="text-sm font-bold text-sky-700">{formatOrDash(reading.humidity, formatHumidity)}</div>
      </div>
      <div className="text-center p-2 bg-sage-50 rounded-lg">
        <div className="text-xs text-gray-400">Wt</div>
        <div className="text-sm font-bold text-sage-700">{formatOrDash(reading.weight, formatWeight)}</div>
      </div>
      <div className="text-center p-2 bg-purple-50 rounded-lg">
        <div className="text-xs text-gray-400">Act</div>
        <div className="text-sm font-bold text-purple-700">
          <NoDataSourceLabel compact />
        </div>
      </div>
    </div>
  )
}

function HiveCard({ hive }: { hive: Hive & { apiary?: { name: string } } }) {
  const navigate = useNavigate()
  const statusVariant = (hive.status === 'healthy' ? 'healthy' : hive.status === 'warning' ? 'warning' : hive.status === 'critical' ? 'critical' : 'inactive') as 'healthy' | 'warning' | 'critical' | 'inactive'

  return (
    <Card
      className="hover:shadow-card-hover hover:-translate-y-0.5 transition-all duration-200 cursor-pointer"
      onClick={() => navigate(`/hives/${hive.id}`)}
    >
      <div className="flex items-start justify-between">
        <div className="flex items-start gap-3">
          <div className="w-10 h-10 bg-honey-100 rounded-xl flex items-center justify-center shrink-0">
            <Hexagon size={20} className="text-honey-600" />
          </div>
          <div>
            <div className="font-display font-bold text-gray-900">{hive.hive_code}</div>
            <div className="text-sm text-gray-500">{hive.name}</div>
            <div className="text-xs text-gray-400 mt-0.5">{hive.apiary?.name}</div>
          </div>
        </div>
        <div className="flex flex-col items-end gap-2">
          <Badge variant={statusVariant} className="capitalize">{hive.status}</Badge>
          {hive.is_sample && <SampleDataBadge />}
          <StatusDot status={hive.status} />
        </div>
      </div>
      <HiveSensorRow hiveId={hive.id} />
      <div className="mt-3 text-xs text-gray-400">{hive.location}</div>
    </Card>
  )
}

function DiscoveredSensorCard({
  device,
  hives,
  onConnected,
}: {
  device: DiscoveredDeviceDto
  hives: Hive[]
  onConnected: () => void
}) {
  const [activationCode, setActivationCode] = useState('')
  const [hiveId, setHiveId] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<string | null>(null)
  const [formError, setFormError] = useState<string | null>(null)

  const submit = async (event: React.FormEvent) => {
    event.preventDefault()
    if (!hiveId || !/^\d{6}$/.test(activationCode)) {
      setFormError('Choose a hive and enter the 6-digit code shown on the sensor.')
      return
    }
    setBusy(true)
    setFormError(null)
    setMessage(null)
    try {
      const result = await claimDevice({
        display_label: device.display_label,
        activation_code: activationCode,
        hive_id: hiveId,
      })
      setMessage(result.message)
      setActivationCode('')
      onConnected()
    } catch (err) {
      setFormError(errorMessage(err))
    } finally {
      setBusy(false)
    }
  }

  const fieldId = device.display_label.replace(/[^A-Za-z0-9]/g, '')

  return (
    <Card className="p-4 border-honey-200 bg-white">
      <div className="flex items-start justify-between gap-3">
        <div className="flex items-start gap-3">
          <div className="w-9 h-9 rounded-xl bg-honey-100 flex items-center justify-center shrink-0">
            <Radio size={18} className="text-honey-600" />
          </div>
          <div>
            <div className="font-semibold text-gray-900">Sensor {device.display_label}</div>
            <div className="text-xs text-gray-400 mt-0.5">
              {device.model} · Found {timeAgo(device.discovered_at)}
            </div>
          </div>
        </div>
        <Badge variant="normal">{device.status}</Badge>
      </div>

      <form onSubmit={submit} className="mt-4 space-y-3">
        <div>
          <label htmlFor={`connect-hive-${fieldId}`} className="block text-xs font-medium text-gray-500 mb-1">
            Connect to a hive
          </label>
          <Select
            id={`connect-hive-${fieldId}`}
            value={hiveId}
            onChange={event => setHiveId(event.target.value)}
            className="w-full"
            required
          >
            <option value="">Choose one of your hives</option>
            {hives.map(hive => (
              <option key={hive.id} value={hive.id}>
                {hive.hive_code} — {hive.name}
              </option>
            ))}
          </Select>
        </div>
        <div>
          <label htmlFor={`activation-code-${fieldId}`} className="block text-xs font-medium text-gray-500 mb-1">
            Activation code
          </label>
          <Input
            id={`activation-code-${fieldId}`}
            value={activationCode}
            onChange={event => setActivationCode(event.target.value.replace(/\D/g, '').slice(0, 6))}
            inputMode="numeric"
            autoComplete="one-time-code"
            maxLength={6}
            placeholder="6-digit code"
            className="tracking-[0.3em]"
            required
          />
          <p className="mt-1 text-xs text-gray-400">Shown on the sensor screen during setup.</p>
        </div>

        {formError && <div role="alert" className="rounded-lg bg-red-50 px-2 py-1.5 text-xs text-red-700">{formError}</div>}
        {message && <div role="status" className="rounded-lg bg-sage-50 px-2 py-1.5 text-xs text-sage-700">{message}</div>}

        <Button type="submit" size="sm" disabled={busy || !hiveId || activationCode.length !== 6}>
          <Link2 size={15} /> {busy ? 'Connecting…' : 'Connect sensor'}
        </Button>
      </form>
    </Card>
  )
}

export default function HivesPage() {
  const { data: hives, loading, error, reload: reloadHives } = useHives()
  const {
    data: discovered,
    loading: discoveryLoading,
    error: discoveryError,
    reload: reloadDiscovered,
  } = useDiscoveredDevices()
  const [search, setSearch] = useState('')
  const [statusFilter, setStatusFilter] = useState<string>('all')
  const [sortBy, setSortBy] = useState<string>('code')

  const filtered = hives
    .filter(h => {
      const q = search.toLowerCase()
      const matchSearch = !q || h.hive_code.toLowerCase().includes(q) || h.name.toLowerCase().includes(q)
      const matchStatus = statusFilter === 'all' || h.status === statusFilter
      return matchSearch && matchStatus
    })
    .sort((a, b) => {
      if (sortBy === 'code') return a.hive_code.localeCompare(b.hive_code)
      if (sortBy === 'status') return a.status.localeCompare(b.status)
      return 0
    })

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} />}
      <PageHeader
        title="Hives"
        description={`${hives.length} hives across all apiaries`}
        actions={
          <Button size="sm">
            <Plus size={16} /> Add Hive
          </Button>
        }
      />

      {/* Live unassigned sensors discovered through the ESP32 provisioning flow. */}
      <Card className="border-honey-200 bg-honey-50/40">
        <div className="flex items-start justify-between gap-3">
          <div>
            <h2 className="font-display font-semibold text-gray-900">New sensor discovered</h2>
            <p className="text-sm text-gray-500 mt-0.5">
              Connect a discovered sensor to one of your hives.
            </p>
          </div>
          {discovered.length > 0 && <Badge variant="warning">{discovered.length} ready</Badge>}
        </div>

        {discoveryLoading ? (
          <Skeleton className="h-24 mt-4" />
        ) : discoveryError ? (
          <div className="mt-4"><ErrorBanner message={discoveryError} /></div>
        ) : discovered.length === 0 ? (
          <p className="mt-3 text-sm text-gray-500">No sensors are waiting to be connected.</p>
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4 mt-4">
            {discovered.map(device => (
              <DiscoveredSensorCard
                key={device.display_label}
                device={device}
                hives={hives}
                onConnected={() => { reloadDiscovered(); reloadHives() }}
              />
            ))}
          </div>
        )}
      </Card>

      {/* Filters */}
      <div className="flex flex-wrap items-center gap-3">
        <div className="relative">
          <Search size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400" />
          <Input
            value={search}
            onChange={e => setSearch(e.target.value)}
            placeholder="Search hives…"
            className="pl-9 w-56"
          />
        </div>
        <Select value={statusFilter} onChange={e => setStatusFilter(e.target.value)}>
          <option value="all">All Status</option>
          <option value="healthy">Healthy</option>
          <option value="warning">Warning</option>
          <option value="critical">Critical</option>
          <option value="inactive">Inactive</option>
        </Select>
        <Select value={sortBy} onChange={e => setSortBy(e.target.value)}>
          <option value="code">Sort: Code</option>
          <option value="status">Sort: Status</option>
        </Select>
        <span className="text-sm text-gray-400 ml-auto">{filtered.length} hives</span>
      </div>

      {/* Status summary */}
      <div className="flex gap-3 flex-wrap">
        {['healthy', 'warning', 'critical', 'inactive'].map(status => {
          const count = hives.filter(h => h.status === status).length
          const variant = (status === 'healthy' ? 'healthy' : status === 'warning' ? 'warning' : status === 'critical' ? 'critical' : 'inactive') as 'healthy' | 'warning' | 'critical' | 'inactive'
          return (
            <button
              key={status}
              onClick={() => setStatusFilter(statusFilter === status ? 'all' : status)}
              className={`flex items-center gap-2 px-3 py-1.5 rounded-full border text-sm font-medium transition-all ${statusFilter === status ? 'ring-2 ring-offset-1 ring-honey-400' : ''}`}
            >
              <Badge variant={variant}>{count} {status}</Badge>
            </button>
          )
        })}
      </div>

      {loading ? (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4">
          {[...Array(6)].map((_, i) => <Skeleton key={i} className="h-48" />)}
        </div>
      ) : filtered.length === 0 ? (
        <EmptyState icon={<Hexagon size={48} />} title="No hives found" description="Try adjusting your search or filters" />
      ) : (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4">
          {filtered.map(hive => <HiveCard key={hive.id} hive={hive as Hive & { apiary?: { name: string } }} />)}
        </div>
      )}
    </div>
  )
}
