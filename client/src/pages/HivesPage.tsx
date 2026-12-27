import React, { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Plus, Search, Hexagon, Radio, Link2, ShieldCheck, X } from 'lucide-react'
import { createHive, useApiaries, useHives, useLatestReading } from '@/hooks/useData'
import { claimDevice, useDiscoveredDevices, verifyDevicePin } from '@/hooks/useDeviceProvisioning'
import {
  Card, Badge, Button, Input, Select, PageHeader, Skeleton, EmptyState,
  StatusDot, ErrorBanner, NoDataSourceLabel, SampleDataBadge,
} from '@/components/ui'
import { useToast } from '@/components/notifications/toast-context'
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
  const toast = useToast()
  const [pin, setPin] = useState('')
  const [hiveId, setHiveId] = useState('')
  const [pinVerified, setPinVerified] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<string | null>(null)
  const [formError, setFormError] = useState<string | null>(null)

  const verifyPin = async (event: React.FormEvent) => {
    event.preventDefault()
    if (!/^\d{6}$/.test(pin)) {
      setFormError('Enter the 6-digit PIN printed on the sensor enclosure.')
      return
    }
    setBusy(true)
    setFormError(null)
    setMessage(null)
    try {
      const result = await verifyDevicePin({ display_label: device.display_label, pin })
      setPin('')
      setPinVerified(true)
      setMessage(result.message)
      toast.success('Device PIN verified', result.message)
    } catch (err) {
      const message = errorMessage(err)
      setPin('')
      setFormError(message)
      toast.error('PIN verification failed', message)
    } finally {
      setBusy(false)
    }
  }

  const assignHive = async (event: React.FormEvent) => {
    event.preventDefault()
    if (!hiveId) {
      setFormError('Choose a hive for this sensor.')
      return
    }
    setBusy(true)
    setFormError(null)
    setMessage(null)
    try {
      const result = await claimDevice({
        display_label: device.display_label,
        hive_id: hiveId,
      })
      setMessage(result.message)
      toast.success('Sensor connected', result.message)
      onConnected()
    } catch (err) {
      const message = errorMessage(err)
      setFormError(message)
      toast.error('Unable to connect sensor', message)
      if (message.toLowerCase().includes('pin')) {
        setPinVerified(false)
      }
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
            <div className="text-xs text-gray-500 mt-1">Device UID: {device.display_label}</div>
          </div>
        </div>
        <Badge variant="normal">{pinVerified ? 'PIN verified' : device.status}</Badge>
      </div>

      {!pinVerified ? (
        <form onSubmit={verifyPin} className="mt-4 space-y-3">
          <div>
            <label htmlFor={`device-pin-${fieldId}`} className="block text-xs font-medium text-gray-500 mb-1">
              Physical PIN
            </label>
            <Input
              id={`device-pin-${fieldId}`}
              type="password"
              value={pin}
              onChange={event => setPin(event.target.value.replace(/\D/g, '').slice(0, 6))}
              inputMode="numeric"
              autoComplete="off"
              maxLength={6}
              placeholder="6-digit PIN"
              className="tracking-[0.3em]"
              required
            />
            <p className="mt-1 text-xs text-gray-400">
              Enter the PIN printed on the physical sensor enclosure. It is not shown in the dashboard after setup.
            </p>
          </div>

          {formError && <div role="alert" className="rounded-lg bg-red-50 px-2 py-1.5 text-xs text-red-700">{formError}</div>}
          {message && <div role="status" className="rounded-lg bg-sage-50 px-2 py-1.5 text-xs text-sage-700">{message}</div>}

          <Button type="submit" size="sm" disabled={busy || pin.length !== 6}>
            <ShieldCheck size={15} /> {busy ? 'Verifying…' : 'Verify device'}
          </Button>
        </form>
      ) : (
        <form onSubmit={assignHive} className="mt-4 space-y-3">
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
            <p className="mt-1 text-xs text-gray-400">PIN verified. Select the hive and confirm assignment.</p>
          </div>

          {formError && <div role="alert" className="rounded-lg bg-red-50 px-2 py-1.5 text-xs text-red-700">{formError}</div>}
          {message && <div role="status" className="rounded-lg bg-sage-50 px-2 py-1.5 text-xs text-sage-700">{message}</div>}

          <div className="flex flex-wrap gap-2">
            <Button type="submit" size="sm" disabled={busy || !hiveId}>
              <Link2 size={15} /> {busy ? 'Connecting…' : 'Confirm assignment'}
            </Button>
            <Button type="button" variant="secondary" size="sm" disabled={busy}
              onClick={() => { setPinVerified(false); setHiveId(''); setMessage(null); setFormError(null) }}>
              Cancel
            </Button>
          </div>
        </form>
      )}
    </Card>
  )
}

function AddHiveDialog({ onClose, onCreated }: { onClose: () => void; onCreated: () => void }) {
  const toast = useToast()
  const { data: apiaries, loading: apiariesLoading, error: apiariesError } = useApiaries()
  const [apiaryId, setApiaryId] = useState('')
  const [hiveCode, setHiveCode] = useState('')
  const [name, setName] = useState('')
  const [status, setStatus] = useState('healthy')
  const [hiveType, setHiveType] = useState('')
  const [installationDate, setInstallationDate] = useState('')
  const [maxCapacityKg, setMaxCapacityKg] = useState('')
  const [notes, setNotes] = useState('')
  const [busy, setBusy] = useState(false)
  const [formError, setFormError] = useState<string | null>(null)

  useEffect(() => {
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') onClose()
    }
    document.addEventListener('keydown', onKeyDown)
    return () => document.removeEventListener('keydown', onKeyDown)
  }, [onClose])

  const submit = async (event: React.FormEvent) => {
    event.preventDefault()
    setFormError(null)
    if (!apiaryId) {
      setFormError('Choose an apiary for this hive.')
      return
    }
    if (!hiveCode.trim() || !name.trim()) {
      setFormError('Hive code and name are required.')
      return
    }
    let capacity: number | null = null
    if (maxCapacityKg.trim() !== '') {
      capacity = Number(maxCapacityKg)
      if (!Number.isFinite(capacity) || capacity <= 0) {
        setFormError('Max capacity must be greater than zero.')
        return
      }
    }
    setBusy(true)
    try {
      await createHive({
        apiary_id: apiaryId,
        hive_code: hiveCode.trim(),
        name: name.trim(),
        status,
        hive_type: hiveType.trim() || undefined,
        installation_date: installationDate || null,
        notes: notes.trim() || null,
        max_capacity_kg: capacity,
      })
      toast.success('Hive created', `${hiveCode.trim()} is ready for monitoring.`)
      onCreated()
      onClose()
    } catch (err) {
      const message = errorMessage(err)
      setFormError(message)
      toast.error('Unable to create hive', message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4">
      <div className="absolute inset-0 bg-black/30 backdrop-blur-sm" onClick={onClose} aria-hidden="true" />
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby="add-hive-title"
        className="relative w-full max-w-lg max-h-[90vh] overflow-y-auto rounded-2xl bg-white shadow-card-hover border border-honey-100 p-6"
      >
        <div className="flex items-start justify-between gap-3 mb-4">
          <div>
            <h2 id="add-hive-title" className="font-display font-bold text-xl text-gray-900">Add Hive</h2>
            <p className="text-sm text-gray-500 mt-1">Register a new hive in one of your apiaries.</p>
          </div>
          <button type="button" onClick={onClose} aria-label="Close add hive dialog" className="text-gray-400 hover:text-gray-600">
            <X size={18} />
          </button>
        </div>

        {apiariesError && <ErrorBanner message={apiariesError} />}
        <form onSubmit={submit} className="space-y-4">
          <div>
            <label htmlFor="add-hive-apiary" className="block text-xs font-medium text-gray-500 mb-1">Apiary</label>
            <Select
              id="add-hive-apiary"
              value={apiaryId}
              onChange={event => setApiaryId(event.target.value)}
              className="w-full"
              disabled={apiariesLoading}
              required
            >
              <option value="">{apiariesLoading ? 'Loading apiaries…' : 'Choose an apiary'}</option>
              {apiaries.map(apiary => (
                <option key={apiary.id} value={apiary.id}>{apiary.name}</option>
              ))}
            </Select>
            {!apiariesLoading && apiaries.length === 0 && (
              <p className="mt-1 text-xs text-amber-700">No apiaries are available for this account yet.</p>
            )}
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="add-hive-code" className="block text-xs font-medium text-gray-500 mb-1">Hive code</label>
              <Input id="add-hive-code" value={hiveCode} onChange={event => setHiveCode(event.target.value)} placeholder="e.g. HIVE-005" maxLength={64} required />
            </div>
            <div>
              <label htmlFor="add-hive-name" className="block text-xs font-medium text-gray-500 mb-1">Name</label>
              <Input id="add-hive-name" value={name} onChange={event => setName(event.target.value)} placeholder="e.g. North Orchard Hive" maxLength={120} required />
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="add-hive-status" className="block text-xs font-medium text-gray-500 mb-1">Status</label>
              <Select id="add-hive-status" value={status} onChange={event => setStatus(event.target.value)} className="w-full">
                <option value="healthy">Healthy</option>
                <option value="warning">Warning</option>
                <option value="critical">Critical</option>
                <option value="inactive">Inactive</option>
                <option value="maintenance">Maintenance</option>
              </Select>
            </div>
            <div>
              <label htmlFor="add-hive-type" className="block text-xs font-medium text-gray-500 mb-1">Hive type</label>
              <Input id="add-hive-type" value={hiveType} onChange={event => setHiveType(event.target.value)} placeholder="e.g. Langstroth" maxLength={80} />
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="add-hive-installed" className="block text-xs font-medium text-gray-500 mb-1">Installation date</label>
              <Input id="add-hive-installed" type="date" value={installationDate} onChange={event => setInstallationDate(event.target.value)} />
            </div>
            <div>
              <label htmlFor="add-hive-capacity" className="block text-xs font-medium text-gray-500 mb-1">Max capacity (kg)</label>
              <Input id="add-hive-capacity" type="number" min="0.01" step="0.1" value={maxCapacityKg} onChange={event => setMaxCapacityKg(event.target.value)} placeholder="Optional" />
            </div>
          </div>

          <div>
            <label htmlFor="add-hive-notes" className="block text-xs font-medium text-gray-500 mb-1">Notes</label>
            <textarea
              id="add-hive-notes"
              value={notes}
              onChange={event => setNotes(event.target.value)}
              rows={3}
              maxLength={2000}
              placeholder="Optional notes about this hive"
              className="w-full px-3 py-2 rounded-xl border border-gray-200 bg-white text-gray-900 placeholder-gray-400 text-sm focus:outline-none focus:ring-2 focus:ring-honey-400 focus:border-transparent"
            />
          </div>

          {formError && <div role="alert" className="rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700">{formError}</div>}

          <div className="flex items-center justify-end gap-2 pt-2">
            <Button variant="secondary" size="sm" onClick={onClose} disabled={busy}>Cancel</Button>
            <Button type="submit" size="sm" disabled={busy || apiariesLoading || apiaries.length === 0}>
              {busy ? 'Creating…' : 'Create hive'}
            </Button>
          </div>
        </form>
      </div>
    </div>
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
  const [addOpen, setAddOpen] = useState(false)

  const filtered = hives
    .filter((h: Hive) => {
      const q = search.toLowerCase()
      const matchSearch = !q || h.hive_code.toLowerCase().includes(q) || h.name.toLowerCase().includes(q)
      const matchStatus = statusFilter === 'all' || h.status === statusFilter
      return matchSearch && matchStatus
    })
    .sort((a: Hive, b: Hive) => {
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
          <Button size="sm" onClick={() => setAddOpen(true)}>
            <Plus size={16} /> Add Hive
          </Button>
        }
      />

      {addOpen && (
        <AddHiveDialog onClose={() => setAddOpen(false)} onCreated={reloadHives} />
      )}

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
          const count = hives.filter((h: Hive) => h.status === status).length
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
          {filtered.map((hive: Hive) => <HiveCard key={hive.id} hive={hive as Hive & { apiary?: { name: string } }} />)}
        </div>
      )}
    </div>
  )
}
