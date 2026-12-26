import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import {
  Activity, AlertTriangle, CheckCircle2, Cpu, Eye, EyeOff, HeartPulse,
  RefreshCw, RotateCcw, Send, Terminal, Trash2, Zap,
} from 'lucide-react'
import { Card, CardHeader, CardTitle, Button, Input, PageHeader, Badge, ErrorBanner } from '@/components/ui'
import { queryClient } from '@/lib/queryClient'
import { queryKeys } from '@/lib/queryKeys'
import { ApiError, errorMessage } from '@/lib/apiClient'
import { cn } from '@/lib/utils'
import {
  callDeviceApi,
  describeDeviceError,
  formatLogBody,
  redactBody,
  redactHeaders,
  seedSimulatedFactoryDevice,
  type SeedFactoryDeviceResponse,
  type SimFetchResult,
  type SimRequestLog,
} from '@/lib/deviceSimulatorApi'

type SimStage = 'idle' | 'discovered' | 'provisioned' | 'streaming'

interface SimState {
  uid: string
  secret: string
  pin: string
  model: string
  firmware: string
  setupToken: string
  deviceToken: string
  stage: SimStage
  autoPollOn: boolean
  temperature: string
  humidity: string
  weight: string
  doorOpen: boolean
  batteryVoltage: string
  batteryPercentage: string
  rssi: string
  sequence: number
  startedAt: number | null
  autoHeartbeatOn: boolean
  autoReadingsOn: boolean
}

const STORAGE_KEY = 'honeychain.device-simulator.v1'
const LOG_STORAGE_KEY = 'honeychain.device-simulator.logs.v1'

const DEFAULT_SIM: SimState = {
  uid: '',
  secret: '',
  pin: '',
  model: 'ESP32',
  firmware: '1.0.0',
  setupToken: '',
  deviceToken: '',
  stage: 'idle',
  autoPollOn: false,
  temperature: '34.2',
  humidity: '61.5',
  weight: '28.4',
  doorOpen: false,
  batteryVoltage: '3.9',
  batteryPercentage: '91',
  rssi: '-58',
  sequence: 0,
  startedAt: null,
  autoHeartbeatOn: false,
  autoReadingsOn: false,
}

const STAGES: { key: SimStage; label: string; badge: 'default' | 'warning' | 'lab' | 'verified' }[] = [
  { key: 'idle', label: 'Not started', badge: 'default' },
  { key: 'discovered', label: 'Waiting for farmer PIN + hive', badge: 'warning' },
  { key: 'provisioned', label: 'Provisioned', badge: 'lab' },
  { key: 'streaming', label: 'Streaming telemetry', badge: 'verified' },
]

const STAGE_HINT: Record<SimStage, string> = {
  idle: 'Generate a simulated device (or enter factory credentials), then run Bootstrap.',
  discovered: 'Waiting for the farmer: open the Hives page, enter the physical PIN, select the owned hive, and confirm assignment. Auto-poll captures the device token once the claim completes.',
  provisioned: 'Device token captured once. The setup token was cleared. Send a heartbeat, health snapshot, or reading to complete the connection.',
  streaming: 'Telemetry is being accepted by the backend. Open the hive detail or dashboard to see the live values.',
}

function loadSimState(): SimState {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    if (!raw) return { ...DEFAULT_SIM }
    const parsed = JSON.parse(raw) as Partial<SimState>
    const stage: SimStage = ['idle', 'discovered', 'provisioned', 'streaming'].includes(String(parsed.stage))
      ? (parsed.stage as SimStage)
      : 'idle'
    return { ...DEFAULT_SIM, ...parsed, stage }
  } catch {
    return { ...DEFAULT_SIM }
  }
}

function loadLogs(): SimRequestLog[] {
  try {
    const raw = sessionStorage.getItem(LOG_STORAGE_KEY)
    if (!raw) return []
    const parsed = JSON.parse(raw) as unknown
    if (!Array.isArray(parsed)) return []
    return parsed
      .filter((entry): entry is SimRequestLog => Boolean(entry) && typeof entry === 'object' && typeof (entry as SimRequestLog).path === 'string')
      .slice(0, 100)
  } catch {
    return []
  }
}

function parseNumber(value: string, fallback: number): number {
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : fallback
}

function clampInt(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, Math.round(value)))
}

function TokenField({ id, label, value, emptyText }: {
  id: string
  label: string
  value: string
  emptyText: string
}) {
  const [visible, setVisible] = useState(false)
  const [copied, setCopied] = useState(false)

  const handleCopy = () => {
    if (!value) return
    navigator.clipboard?.writeText(value)
      .then(() => {
        setCopied(true)
        window.setTimeout(() => setCopied(false), 1500)
      })
      .catch(() => undefined)
  }

  return (
    <div>
      <label htmlFor={id} className="mb-1 block text-xs font-medium text-gray-500">{label}</label>
      <div className="flex items-center gap-1.5">
        <Input
          id={id}
          readOnly
          value={value ? (visible ? value : '•'.repeat(24)) : ''}
          placeholder={emptyText}
          className="font-mono text-xs"
        />
        <Button variant="ghost" size="sm" onClick={() => setVisible(v => !v)} disabled={!value}>
          {visible ? <EyeOff size={14} /> : <Eye size={14} />}
          <span className="text-xs">{visible ? 'Hide' : 'Show'}</span>
        </Button>
        <Button variant="ghost" size="sm" onClick={handleCopy} disabled={!value}>
          <span className="text-xs">{copied ? 'Copied' : 'Copy'}</span>
        </Button>
      </div>
    </div>
  )
}

function LogRow({ entry }: { entry: SimRequestLog }) {
  const statusLabel = entry.networkError ? 'ERR' : entry.status ?? '—'
  const failed = !entry.ok
  const time = new Date(entry.at).toLocaleTimeString()
  const hasRequestBody = entry.requestBody !== undefined && entry.requestBody !== null
  const hasResponseBody = entry.responseBody !== null
    && entry.responseBody !== undefined
    && entry.responseBody !== ''

  return (
    <details className="rounded-xl border border-gray-100 bg-gray-50/70 open:bg-white">
      <summary className="flex cursor-pointer flex-wrap items-center gap-2 px-3 py-2 text-xs">
        <span className="font-mono text-gray-400">{time}</span>
        <span className={cn(
          'rounded px-1.5 py-0.5 font-semibold',
          entry.method === 'GET' ? 'bg-sky-100 text-sky-700' : 'bg-honey-100 text-honey-700',
        )}>
          {entry.method}
        </span>
        <span className="break-all font-mono text-gray-700">{entry.path}</span>
        <span className={cn(
          'rounded px-1.5 py-0.5 font-semibold',
          failed ? 'bg-red-100 text-red-700' : 'bg-sage-100 text-sage-700',
        )}>
          {statusLabel}
        </span>
        <span className="text-gray-400">{entry.durationMs} ms</span>
        {entry.label && <span className="text-gray-400">· {entry.label}</span>}
      </summary>
      <div className="space-y-3 border-t border-gray-100 px-3 py-3 text-xs">
        {entry.networkError && (
          <div className="flex items-center gap-1.5 text-red-600">
            <AlertTriangle size={13} /> {entry.networkError}
          </div>
        )}
        <div>
          <div className="mb-1 font-semibold text-gray-500">Request headers (redacted)</div>
          <pre className="overflow-x-auto rounded-lg bg-gray-900 p-2.5 font-mono text-[11px] leading-relaxed text-gray-100">
            {formatLogBody(entry.requestHeaders)}
          </pre>
        </div>
        {hasRequestBody && (
          <div>
            <div className="mb-1 font-semibold text-gray-500">Request body</div>
            <pre className="overflow-x-auto rounded-lg bg-gray-900 p-2.5 font-mono text-[11px] leading-relaxed text-gray-100">
              {formatLogBody(entry.requestBody)}
            </pre>
          </div>
        )}
        {hasResponseBody && (
          <div>
            <div className="mb-1 font-semibold text-gray-500">Response body (secrets redacted)</div>
            <pre className="overflow-x-auto rounded-lg bg-gray-900 p-2.5 font-mono text-[11px] leading-relaxed text-gray-100">
              {formatLogBody(entry.responseBody)}
            </pre>
          </div>
        )}
      </div>
    </details>
  )
}

export default function DeviceSimulatorPage() {
  const navigate = useNavigate()
  const [sim, setSim] = useState<SimState>(loadSimState)
  const [logs, setLogs] = useState<SimRequestLog[]>(loadLogs)
  const [pending, setPending] = useState<Record<string, boolean>>({})
  const [seeding, setSeeding] = useState(false)
  const [lastError, setLastError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [clock, setClock] = useState(() => Date.now())

  const simRef = useRef(sim)
  const busyRef = useRef<Record<string, boolean>>({})

  useEffect(() => {
    simRef.current = sim
  }, [sim])

  useEffect(() => {
    try {
      sessionStorage.setItem(STORAGE_KEY, JSON.stringify(sim))
    } catch {
      // Session storage is best-effort; the simulator still works in memory.
    }
  }, [sim])

  useEffect(() => {
    try {
      sessionStorage.setItem(LOG_STORAGE_KEY, JSON.stringify(logs))
    } catch {
      // Log persistence is best-effort; entries remain visible in memory.
    }
  }, [logs])

  const pushLog = useCallback((entry: SimRequestLog) => {
    setLogs(prev => [entry, ...prev].slice(0, 100))
  }, [])

  /** Runs one device-facing request with overlap guard and redacted logging. */
  const runDeviceCall = useCallback(async (
    key: string,
    method: 'GET' | 'POST',
    path: string,
    options: { headers?: Record<string, string>; body?: unknown; label?: string } = {},
  ): Promise<SimFetchResult | null> => {
    if (busyRef.current[key]) return null
    busyRef.current[key] = true
    setPending(prev => ({ ...prev, [key]: true }))
    const at = new Date().toISOString()
    const started = performance.now()
    try {
      const result = await callDeviceApi(method, path, options)
      const durationMs = Math.round(performance.now() - started)
      const requestHeaders = redactHeaders({
        ...(options.body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(options.headers ?? {}),
      })
      pushLog({
        id: crypto.randomUUID(),
        at,
        method,
        path,
        status: result.status || null,
        ok: result.ok,
        durationMs,
        requestHeaders,
        requestBody: redactBody(options.body),
        responseBody: redactBody(result.body),
        ...(result.networkError ? { networkError: result.networkError } : {}),
        ...(options.label ? { label: options.label } : {}),
      })
      return result
    } finally {
      busyRef.current[key] = false
      setPending(prev => ({ ...prev, [key]: false }))
    }
  }, [pushLog])

  const handleGenerate = useCallback(async () => {
    if (busyRef.current.seed) return
    busyRef.current.seed = true
    setSeeding(true)
    setLastError(null)
    setNotice(null)
    const started = performance.now()
    const at = new Date().toISOString()
    const model = simRef.current.model.trim() || 'ESP32'
    try {
      const result: SeedFactoryDeviceResponse = await seedSimulatedFactoryDevice({ model })
      setSim(prev => ({
        ...prev,
        uid: result.device_uid,
        secret: result.activation_secret,
        pin: result.physical_pin,
        model: result.model || model,
        setupToken: '',
        deviceToken: '',
        stage: 'idle',
        autoPollOn: false,
        autoHeartbeatOn: false,
        autoReadingsOn: false,
        sequence: 0,
        startedAt: null,
      }))
      pushLog({
        id: crypto.randomUUID(),
        at,
        method: 'POST',
        path: '/api/dev/simulator/factory-devices',
        status: 201,
        ok: true,
        durationMs: Math.round(performance.now() - started),
        requestHeaders: { 'Content-Type': 'application/json' },
        requestBody: { model },
        responseBody: {
          ...result,
          activation_secret: '[redacted]',
          physical_pin: '[redacted]',
        },
        label: 'Seed factory device (local dev only)',
      })
      setNotice('Simulated factory device created. The raw factory secret and PIN are shown once on the left — run Bootstrap next.')
    } catch (err) {
      if (err instanceof ApiError && err.status === 404) {
        setLastError('The local simulator seeding endpoint is disabled (404). Start the backend via run-local.ps1 or set DEVICE_SIMULATOR_ENABLED=true, or paste existing factory credentials manually.')
      } else {
        setLastError(errorMessage(err))
      }
    } finally {
      busyRef.current.seed = false
      setSeeding(false)
    }
  }, [pushLog])

  const handleBootstrap = useCallback(async () => {
    const current = simRef.current
    const uid = current.uid.trim().toUpperCase()
    const secret = current.secret.trim()
    if (!/^[A-Z0-9][A-Z0-9-]{2,39}$/.test(uid)) {
      setLastError('Device UID must be 3–40 characters using uppercase letters, digits, and hyphens.')
      return
    }
    if (secret.length < 16 || secret.length > 128) {
      setLastError('Factory activation secret must be 16–128 characters.')
      return
    }
    setLastError(null)
    setNotice(null)
    const result = await runDeviceCall('bootstrap', 'POST', '/api/device-provisioning/bootstrap', {
      body: {
        device_uid: uid,
        activation_secret: secret,
        model: current.model.trim() || 'ESP32',
        firmware_version: current.firmware.trim() || '1.0.0',
      },
      label: 'Bootstrap',
    })
    if (!result) return
    if (result.ok) {
      const body = result.body as Record<string, unknown> | null
      const setupToken = typeof body?.setup_token === 'string' ? body.setup_token : ''
      setSim(prev => ({
        ...prev,
        uid,
        secret,
        setupToken,
        deviceToken: '',
        stage: 'discovered',
        autoPollOn: Boolean(setupToken),
        autoHeartbeatOn: false,
        autoReadingsOn: false,
        sequence: 0,
        startedAt: null,
      }))
      setNotice('Device discovered. Enter the physical PIN and assign a hive on the Hives page; status polling will capture the one-time device token.')
    } else {
      setLastError(describeDeviceError(result, 'bootstrap'))
    }
  }, [runDeviceCall])

  const pollStatus = useCallback(async () => {
    const current = simRef.current
    if (!current.uid || !current.setupToken) return
    const result = await runDeviceCall(
      'status',
      'GET',
      `/api/device-provisioning/status?device_uid=${encodeURIComponent(current.uid)}`,
      {
        headers: { 'X-Device-Setup-Token': current.setupToken },
        label: 'Poll status',
      },
    )
    if (!result) return
    if (result.ok) {
      const body = result.body as Record<string, unknown> | null
      const status = typeof body?.status === 'string' ? body.status : ''
      const token = typeof body?.device_token === 'string' ? body.device_token : ''
      if (token) {
        setSim(prev => ({
          ...prev,
          deviceToken: token,
          setupToken: '',
          stage: 'provisioned',
          autoPollOn: false,
          startedAt: Date.now(),
        }))
        setLastError(null)
        setNotice('Device token captured once. The setup token has been cleared. Send a heartbeat or reading next.')
        void queryClient.invalidateQueries({ queryKey: queryKeys.hives() })
      } else {
        setSim(prev => ({ ...prev, stage: prev.stage === 'idle' ? 'discovered' : prev.stage }))
        if (['discovered', 'pin_verified', 'claimed', 'assigned'].includes(status)) {
          const waiting = 'Status: waiting for the farmer to verify the PIN and confirm the hive on the Hives page.'
          setNotice(prev => (prev === waiting ? prev : waiting))
        }
      }
    } else {
      setSim(prev => ({ ...prev, autoPollOn: false }))
      setLastError(describeDeviceError(result, 'status'))
    }
  }, [runDeviceCall])

  const recordIngestResult = useCallback((result: SimFetchResult) => {
    if (result.ok) {
      setLastError(null)
      setSim(prev => ({ ...prev, stage: 'streaming' }))
      // Let the dashboard / hive pages reflect the new reading immediately.
      void queryClient.invalidateQueries({ queryKey: queryKeys.hives() })
      return
    }
    setLastError(describeDeviceError(result, 'ingest'))
    if (result.status === 401 || result.status === 429) {
      setSim(prev => ({ ...prev, autoHeartbeatOn: false, autoReadingsOn: false }))
    }
  }, [])

  const sendHeartbeat = useCallback(async () => {
    const current = simRef.current
    if (!current.deviceToken) {
      setLastError('No device token yet. Run Bootstrap, complete PIN verification + hive assignment on Hives, then poll status.')
      return
    }
    const uptime = current.startedAt ? Math.max(0, Math.round((Date.now() - current.startedAt) / 1000)) : 0
    const result = await runDeviceCall('heartbeat', 'POST', '/api/ingest/heartbeat', {
      headers: { 'X-Device-Token': current.deviceToken },
      body: {
        device_code: current.uid,
        firmware_version: current.firmware.trim() || '1.0.0',
        uptime_seconds: uptime,
        wifi_rssi: clampInt(parseNumber(current.rssi, -58), -120, 0),
        free_heap: 180000,
        device_status: 'online',
        timestamp: new Date().toISOString(),
      },
      label: 'Heartbeat',
    })
    if (!result) return
    recordIngestResult(result)
  }, [recordIngestResult, runDeviceCall])

  const sendHealth = useCallback(async () => {
    const current = simRef.current
    if (!current.deviceToken) {
      setLastError('No device token yet. Run Bootstrap, complete PIN verification + hive assignment on Hives, then poll status.')
      return
    }
    const rssi = clampInt(parseNumber(current.rssi, -58), -120, 0)
    const uptime = current.startedAt ? Math.max(0, Math.round((Date.now() - current.startedAt) / 1000)) : 0
    const result = await runDeviceCall('health', 'POST', '/api/ingest/health', {
      headers: { 'X-Device-Token': current.deviceToken },
      body: {
        device_code: current.uid,
        battery_voltage: parseNumber(current.batteryVoltage, 3.9),
        wifi_rssi: rssi,
        battery_percentage: clampInt(parseNumber(current.batteryPercentage, 91), 0, 100),
        signal_strength: rssi,
        uptime_seconds: uptime,
        device_status: 'online',
        recorded_at: new Date().toISOString(),
      },
      label: 'Health snapshot',
    })
    if (!result) return
    recordIngestResult(result)
  }, [recordIngestResult, runDeviceCall])

  const sendReading = useCallback(async () => {
    const current = simRef.current
    if (!current.deviceToken) {
      setLastError('No device token yet. Run Bootstrap, complete PIN verification + hive assignment on Hives, then poll status.')
      return
    }
    const temperature = Number(current.temperature)
    const humidity = Number(current.humidity)
    const weight = Number(current.weight)
    if (![temperature, humidity, weight].every(Number.isFinite)) {
      setLastError('Temperature, humidity, and weight must be valid numbers.')
      return
    }
    const nextSequence = current.sequence + 1
    const result = await runDeviceCall('reading', 'POST', '/api/ingest/readings', {
      headers: { 'X-Device-Token': current.deviceToken },
      body: {
        device_code: current.uid,
        temperature,
        humidity,
        weight_kg: weight,
        door_open: current.doorOpen,
        recorded_at: new Date().toISOString(),
        message_id: crypto.randomUUID(),
        sequence: nextSequence,
      },
      label: 'Sensor reading',
    })
    if (!result) return
    if (result.ok) {
      setSim(prev => ({ ...prev, sequence: nextSequence }))
    }
    recordIngestResult(result)
  }, [recordIngestResult, runDeviceCall])

  const handleReset = useCallback(() => {
    setSim({ ...DEFAULT_SIM })
    setLogs([])
    setLastError(null)
    setNotice(null)
    busyRef.current = {}
    try {
      sessionStorage.removeItem(STORAGE_KEY)
      sessionStorage.removeItem(LOG_STORAGE_KEY)
    } catch {
      // ignore
    }
  }, [])

  // Auto-poll the device status until the one-time device token is issued.
  useEffect(() => {
    if (!sim.autoPollOn || !sim.setupToken || !sim.uid) return
    const intervalId = window.setInterval(() => {
      void pollStatus()
    }, 4000)
    return () => window.clearInterval(intervalId)
  }, [sim.autoPollOn, sim.setupToken, sim.uid, pollStatus])

  // Optional ESP32-like loops; both stop automatically if the device token is rejected.
  useEffect(() => {
    if (!sim.autoHeartbeatOn || !sim.deviceToken) return
    const intervalId = window.setInterval(() => {
      void sendHeartbeat()
    }, 30_000)
    return () => window.clearInterval(intervalId)
  }, [sim.autoHeartbeatOn, sim.deviceToken, sendHeartbeat])

  useEffect(() => {
    if (!sim.autoReadingsOn || !sim.deviceToken) return
    const intervalId = window.setInterval(() => {
      void sendReading()
    }, 3000)
    return () => window.clearInterval(intervalId)
  }, [sim.autoReadingsOn, sim.deviceToken, sendReading])

  useEffect(() => {
    if (!sim.startedAt) return
    const intervalId = window.setInterval(() => setClock(Date.now()), 1000)
    return () => window.clearInterval(intervalId)
  }, [sim.startedAt])

  const currentStage = STAGES.find(stage => stage.key === sim.stage) ?? STAGES[0]
  const hasDeviceToken = Boolean(sim.deviceToken)
  const uptimeSeconds = sim.startedAt ? Math.max(0, Math.round((clock - sim.startedAt) / 1000)) : 0

  return (
    <div className="space-y-6">
      <PageHeader
        title="ESP32 Device Simulator"
        description="Run the real device provisioning and telemetry requests from the browser instead of Postman."
        badge={<Badge variant="warning">Local development</Badge>}
        actions={
          <Button id="sim-reset" variant="secondary" size="sm" onClick={handleReset}>
            <RotateCcw size={15} /> Reset simulator
          </Button>
        }
      />

      <div className="flex flex-col gap-3 rounded-2xl border border-sky-200 bg-sky-50 px-4 py-3 text-sm text-sky-900 sm:flex-row sm:items-center sm:justify-between">
        <p>
          Simulated device requests are real HTTP calls to the Honey Chain API. Farmer steps — verifying the physical PIN
          and assigning a hive — happen on the real Hives page. Nothing is written directly to the database and no
          production data is implied.
        </p>
        <Button id="sim-open-hives" variant="secondary" size="sm" onClick={() => navigate('/hives')} className="shrink-0">
          Open Hives page
        </Button>
      </div>

      {lastError && (
        <div id="sim-error">
          <ErrorBanner message={lastError} />
        </div>
      )}

      {notice && (
        <div id="sim-notice" role="status" className="flex items-start gap-2 rounded-xl border border-sage-200 bg-sage-50 px-4 py-3 text-sm text-sage-800">
          <CheckCircle2 size={16} className="mt-0.5 shrink-0" />
          <span>{notice}</span>
        </div>
      )}

      <div className="grid gap-4 xl:grid-cols-3">
        {/* 1. Factory identity */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <span className="flex h-6 w-6 items-center justify-center rounded-full bg-honey-100 text-xs font-bold text-honey-700">1</span>
              Factory device
            </CardTitle>
          </CardHeader>
          <p className="mb-4 text-xs text-gray-500">
            Generate a local simulated factory device, or paste the UID, factory secret, and physical PIN from your own
            provisioning record. Hashes are stored server-side; raw values are returned once.
          </p>
          <div className="space-y-3">
            <div>
              <label htmlFor="sim-uid" className="mb-1 block text-xs font-medium text-gray-500">Device UID</label>
              <Input
                id="sim-uid"
                value={sim.uid}
                onChange={event => setSim(prev => ({ ...prev, uid: event.target.value }))}
                placeholder="HC-SIM-1A2B3C4D"
                autoComplete="off"
                spellCheck={false}
                className="font-mono"
              />
            </div>
            <div>
              <label htmlFor="sim-secret" className="mb-1 block text-xs font-medium text-gray-500">Factory activation secret</label>
              <Input
                id="sim-secret"
                value={sim.secret}
                onChange={event => setSim(prev => ({ ...prev, secret: event.target.value }))}
                placeholder="16–128 character factory secret"
                autoComplete="off"
                spellCheck={false}
                className="font-mono text-xs"
              />
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label htmlFor="sim-pin" className="mb-1 block text-xs font-medium text-gray-500">Physical PIN</label>
                <Input
                  id="sim-pin"
                  value={sim.pin}
                  onChange={event => setSim(prev => ({ ...prev, pin: event.target.value.replace(/\D/g, '').slice(0, 6) }))}
                  placeholder="6 digits"
                  inputMode="numeric"
                  autoComplete="off"
                  className="font-mono"
                />
              </div>
              <div>
                <label htmlFor="sim-model" className="mb-1 block text-xs font-medium text-gray-500">Model</label>
                <Input
                  id="sim-model"
                  value={sim.model}
                  onChange={event => setSim(prev => ({ ...prev, model: event.target.value }))}
                  placeholder="ESP32"
                />
              </div>
            </div>
            <div>
              <label htmlFor="sim-firmware" className="mb-1 block text-xs font-medium text-gray-500">Firmware version</label>
              <Input
                id="sim-firmware"
                value={sim.firmware}
                onChange={event => setSim(prev => ({ ...prev, firmware: event.target.value }))}
                placeholder="1.0.0"
              />
            </div>
            <div className="flex flex-wrap gap-2 pt-1">
              <Button id="sim-generate" size="sm" onClick={() => void handleGenerate()} disabled={seeding}>
                <Cpu size={15} /> {seeding ? 'Generating…' : 'Generate simulated device'}
              </Button>
            </div>
            <p className="text-[11px] text-gray-400">
              Generation calls the local-only seed endpoint. It is disabled unless the backend runs with
              DEVICE_SIMULATOR_ENABLED=true (run-local.ps1 sets this for local development).
            </p>
            <p className="text-[11px] text-gray-400">
              The physical PIN is entered by the farmer on the Hives page — it is never sent by the device itself.
            </p>
          </div>
        </Card>

        {/* 2. Provisioning */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <span className="flex h-6 w-6 items-center justify-center rounded-full bg-honey-100 text-xs font-bold text-honey-700">2</span>
              Provisioning
            </CardTitle>
            <Badge variant={currentStage.badge}>
              <span id="sim-stage">{currentStage.label}</span>
            </Badge>
          </CardHeader>
          <p className="mb-4 text-xs text-gray-500">{STAGE_HINT[sim.stage]}</p>
          <div className="mb-4 flex items-center gap-1.5" aria-hidden="true">
            {STAGES.map((stage, index) => {
              const activeIndex = STAGES.findIndex(item => item.key === sim.stage)
              const done = index <= activeIndex && sim.stage !== 'idle'
              return (
                <div
                  key={stage.key}
                  className={cn(
                    'h-1.5 flex-1 rounded-full transition-colors',
                    done ? 'bg-honey-500' : 'bg-gray-100',
                  )}
                />
              )
            })}
          </div>
          <div className="space-y-3">
            <div className="flex flex-wrap gap-2">
              <Button
                id="sim-bootstrap"
                size="sm"
                onClick={() => void handleBootstrap()}
                disabled={pending.bootstrap || seeding || !sim.uid.trim() || !sim.secret.trim()}
              >
                <Zap size={15} /> {pending.bootstrap ? 'Bootstrapping…' : 'Bootstrap device'}
              </Button>
              <Button
                id="sim-poll"
                variant="secondary"
                size="sm"
                onClick={() => void pollStatus()}
                disabled={!sim.setupToken || pending.status}
              >
                <RefreshCw size={15} className={pending.status ? 'animate-spin' : ''} />
                {pending.status ? 'Polling…' : 'Poll status'}
              </Button>
            </div>
            <label className="flex items-center gap-2 text-xs text-gray-600">
              <input
                id="sim-auto-poll"
                type="checkbox"
                className="h-4 w-4 accent-amber-500"
                checked={sim.autoPollOn}
                disabled={!sim.setupToken}
                onChange={event => setSim(prev => ({ ...prev, autoPollOn: event.target.checked }))}
              />
              Auto-poll status every 4s until the device token is issued
            </label>
            <div className="rounded-xl border border-gray-100 bg-gray-50 px-3 py-2.5 text-xs text-gray-600">
              <div className="font-semibold text-gray-700">Farmer step (on the Hives page)</div>
              <ol className="mt-1 list-decimal space-y-1 pl-4">
                <li>Open <span className="font-medium">Hives</span> and find this sensor under “New sensor discovered”.</li>
                <li>Enter the physical PIN and click <span className="font-medium">Verify device</span>.</li>
                <li>Select an owned hive and click <span className="font-medium">Confirm assignment</span>.</li>
              </ol>
              <button
                type="button"
                onClick={() => navigate('/hives')}
                className="mt-2 font-medium text-honey-700 underline-offset-2 hover:underline"
              >
                Go to Hives
              </button>
            </div>
            <TokenField
              id="sim-setup-token"
              label="Setup token (one-time, short-lived)"
              value={sim.setupToken}
              emptyText="Issued after bootstrap"
            />
            <TokenField
              id="sim-device-token"
              label="Device token (returned once after claim)"
              value={sim.deviceToken}
              emptyText="Capture by polling status after the farmer claim"
            />
          </div>
        </Card>

        {/* 3. Telemetry */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <span className="flex h-6 w-6 items-center justify-center rounded-full bg-honey-100 text-xs font-bold text-honey-700">3</span>
              Simulated telemetry
            </CardTitle>
            <Badge variant={hasDeviceToken ? 'normal' : 'inactive'}>
              {hasDeviceToken ? 'Device token ready' : 'Needs device token'}
            </Badge>
          </CardHeader>
          <p className="mb-4 text-xs text-gray-500">
            Values are sent through the real ingest endpoints with the device token in{' '}
            <span className="font-mono">X-Device-Token</span>. Accepted readings appear on the assigned hive and dashboard.
          </p>
          <div className="space-y-3">
            <div className="grid grid-cols-3 gap-2">
              <div>
                <label htmlFor="sim-temp" className="mb-1 block text-xs font-medium text-gray-500">Temp (°C)</label>
                <Input
                  id="sim-temp"
                  value={sim.temperature}
                  onChange={event => setSim(prev => ({ ...prev, temperature: event.target.value }))}
                  inputMode="decimal"
                />
              </div>
              <div>
                <label htmlFor="sim-humidity" className="mb-1 block text-xs font-medium text-gray-500">Humidity (%)</label>
                <Input
                  id="sim-humidity"
                  value={sim.humidity}
                  onChange={event => setSim(prev => ({ ...prev, humidity: event.target.value }))}
                  inputMode="decimal"
                />
              </div>
              <div>
                <label htmlFor="sim-weight" className="mb-1 block text-xs font-medium text-gray-500">Weight (kg)</label>
                <Input
                  id="sim-weight"
                  value={sim.weight}
                  onChange={event => setSim(prev => ({ ...prev, weight: event.target.value }))}
                  inputMode="decimal"
                />
              </div>
            </div>
            <label className="flex items-center gap-2 text-xs text-gray-600">
              <input
                id="sim-door"
                type="checkbox"
                className="h-4 w-4 accent-amber-500"
                checked={sim.doorOpen}
                onChange={event => setSim(prev => ({ ...prev, doorOpen: event.target.checked }))}
              />
              Hive door open
            </label>
            <div className="grid grid-cols-3 gap-2">
              <div>
                <label htmlFor="sim-battery-voltage" className="mb-1 block text-xs font-medium text-gray-500">Battery (V)</label>
                <Input
                  id="sim-battery-voltage"
                  value={sim.batteryVoltage}
                  onChange={event => setSim(prev => ({ ...prev, batteryVoltage: event.target.value }))}
                  inputMode="decimal"
                />
              </div>
              <div>
                <label htmlFor="sim-battery-pct" className="mb-1 block text-xs font-medium text-gray-500">Battery (%)</label>
                <Input
                  id="sim-battery-pct"
                  value={sim.batteryPercentage}
                  onChange={event => setSim(prev => ({ ...prev, batteryPercentage: event.target.value }))}
                  inputMode="numeric"
                />
              </div>
              <div>
                <label htmlFor="sim-rssi" className="mb-1 block text-xs font-medium text-gray-500">Wi-Fi RSSI</label>
                <Input
                  id="sim-rssi"
                  value={sim.rssi}
                  onChange={event => setSim(prev => ({ ...prev, rssi: event.target.value }))}
                  inputMode="numeric"
                />
              </div>
            </div>
            <div className="flex flex-wrap gap-2 pt-1">
              <Button
                id="sim-heartbeat"
                variant="secondary"
                size="sm"
                onClick={() => void sendHeartbeat()}
                disabled={!hasDeviceToken || pending.heartbeat}
              >
                <HeartPulse size={15} /> {pending.heartbeat ? 'Sending…' : 'Send heartbeat'}
              </Button>
              <Button
                id="sim-health"
                variant="secondary"
                size="sm"
                onClick={() => void sendHealth()}
                disabled={!hasDeviceToken || pending.health}
              >
                <Activity size={15} /> {pending.health ? 'Sending…' : 'Send health'}
              </Button>
              <Button
                id="sim-reading"
                size="sm"
                onClick={() => void sendReading()}
                disabled={!hasDeviceToken || pending.reading}
              >
                <Send size={15} /> {pending.reading ? 'Sending…' : 'Send reading'}
              </Button>
            </div>
            <div className="space-y-1.5 rounded-xl border border-gray-100 bg-gray-50 px-3 py-2.5">
              <label className="flex items-center gap-2 text-xs text-gray-600">
                <input
                  id="sim-auto-heartbeat"
                  type="checkbox"
                  className="h-4 w-4 accent-amber-500"
                  checked={sim.autoHeartbeatOn}
                  disabled={!hasDeviceToken}
                  onChange={event => setSim(prev => ({ ...prev, autoHeartbeatOn: event.target.checked }))}
                />
                Auto heartbeat every 30s
              </label>
              <label className="flex items-center gap-2 text-xs text-gray-600">
                <input
                  id="sim-auto-readings"
                  type="checkbox"
                  className="h-4 w-4 accent-amber-500"
                  checked={sim.autoReadingsOn}
                  disabled={!hasDeviceToken}
                  onChange={event => setSim(prev => ({ ...prev, autoReadingsOn: event.target.checked }))}
                />
                Auto reading every 3s (real ESP32 cadence)
              </label>
              <p className="pt-1 text-[11px] text-gray-400">
                Next sequence: {sim.sequence + 1} · Uptime: {uptimeSeconds}s. Loops stop automatically on 401 or 429.
              </p>
            </div>
          </div>
        </Card>
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            <Terminal size={18} /> Request / response log
            <span className="text-xs font-normal text-gray-400">({logs.length})</span>
          </CardTitle>
          <Button variant="ghost" size="sm" onClick={() => setLogs([])} disabled={logs.length === 0}>
            <Trash2 size={14} /> Clear log
          </Button>
        </CardHeader>
        {logs.length === 0 ? (
          <p className="py-6 text-center text-sm text-gray-400">
            No requests yet. Generate a device and run Bootstrap to see each request, status, and redacted payload here.
          </p>
        ) : (
          <div id="sim-log" className="space-y-2">
            {logs.map(entry => (
              <LogRow key={entry.id} entry={entry} />
            ))}
          </div>
        )}
      </Card>
    </div>
  )
}
