import { useState, useEffect } from 'react'
import { supabase } from '@/lib/supabase'
import { useApiary } from '@/contexts/ApiaryContext'
import * as apiClient from '@/lib/apiClient'
import type {
  Apiary, Hive, SensorReading, HiveOpening, AIInsight,
} from '@/lib/supabase'
import type {
  HiveDto, HivesResponse, LatestReadingDto, TelemetryPointDto, TelemetryResponse,
  HiveOpeningDto, HiveOpeningsResponse, HiveSummaryDto, ReadingSource,
  HiveObservationDto, HiveObservationsResponse,
  BatchSummaryDto, BatchesResponse, BatchDetailDto, PublicVerificationDto,
  HarvestGoalProgressResponse, HarvestGoalUpsertRequest, HarvestBaselineResetRequest,
  StartHarvestResponse, HarvestSessionResponse, HarvestConfirmationResponse,
  HiveWeightStateDto, ApiariesResponse, CreateHiveRequest,
} from '@/types/api'

// The live backend has no producer for bee activity, so it is never invented.
export type LiveReading = Omit<SensorReading, 'temperature' | 'humidity' | 'weight' | 'bee_activity'> & {
  temperature: number | null
  humidity: number | null
  weight: number | null
  bee_activity?: number | null
  source?: ReadingSource
  sample_count?: number | null
}

export function readingSourceLabel(source?: string | null): string {
  if (source === 'aggregate') return '10-min aggregate'
  if (source === 'raw') return 'raw'
  if (source === 'manual_reconciliation') return 'manual recalibration'
  if (source === 'harvest_adjustment') return 'confirmed harvest adjustment'
  if (source === 'sensor') return 'sensor'
  return 'unknown source'
}

export const AI_MODULE_PENDING_MESSAGE = 'AI insights are pending migration to the live schema.'

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i

/** Never send non-UUID route parameters to the REST API. */
function isUuid(value?: string): value is string {
  return Boolean(value && UUID_PATTERN.test(value))
}

function toUiHive(dto: HiveDto): Hive {
  return {
    id: dto.id,
    hive_code: dto.hive_code,
    name: dto.name,
    apiary_id: dto.apiary_id,
    location: dto.location ?? dto.apiary_name ?? '',
    status: dto.status as Hive['status'],
    installed_at: dto.installed_at ?? '',
    created_at: dto.installed_at ?? '',
    is_sample: dto.is_sample ?? false,
    device_id: dto.device_id,
    device_status: dto.device_status,
    last_seen_at: dto.last_seen_at,
    last_heartbeat_at: dto.last_heartbeat_at ?? null,
    last_telemetry_at: dto.last_telemetry_at ?? null,
    apiary: {
      id: dto.apiary_id,
      name: dto.apiary_name,
      location: dto.location ?? '',
      description: '',
      created_at: dto.installed_at ?? '',
    },
  }
}

function toLiveReading(dto: LatestReadingDto | TelemetryPointDto, hiveId: string): LiveReading {
  return {
    id: `${hiveId}:${dto.recorded_at}`,
    hive_id: hiveId,
    temperature: dto.temperature,
    humidity: dto.humidity,
    weight: dto.weight,
    recorded_at: dto.recorded_at,
    bee_activity: undefined,
    source: dto.source,
    ...('sample_count' in dto ? { sample_count: dto.sample_count } : {}),
  }
}

function toUiOpening(dto: HiveOpeningDto): HiveOpening {
  return {
    id: dto.id,
    hive_id: dto.hive_id,
    opened_at: dto.opened_at,
    closed_at: dto.closed_at,
    duration_minutes: dto.duration_minutes,
    reason: dto.reason as HiveOpening['reason'],
    created_at: dto.opened_at,
  }
}

// ─── Apiaries ─────────────────────────────────────────────────────────────────
export function useApiaries() {
  const [data, setData] = useState<Apiary[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false
    setLoading(true)
    setError(null)

    // Ownership-scoped apiary list, including apiaries that do not have a hive yet.
    apiClient.get<ApiariesResponse>('/api/apiaries')
      .then(response => {
        if (cancelled) return
        setData(response.apiaries.map(apiary => ({
          id: apiary.id,
          name: apiary.name,
          location: apiary.location ?? '',
          description: apiary.description ?? '',
          created_at: apiary.created_at ?? '',
        })))
      })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [])

  return { data, loading, error }
}

// ─── Hives ────────────────────────────────────────────────────────────────────
export function useHives() {
  const { selectedApiaryId } = useApiary()
  const [data, setData] = useState<Hive[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    let cancelled = false

    setLoading(true)
    setError(null)
    setData([])
    apiClient.get<HivesResponse>('/api/hives')
      .then(response => {
        if (cancelled) return
        const mapped = response.hives.map(toUiHive)
        setData(selectedApiaryId ? mapped.filter(hive => hive.apiary_id === selectedApiaryId) : mapped)
      })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [selectedApiaryId, reloadKey])

  return {
    data,
    loading,
    error,
    reload: () => {
      apiClient.invalidateCache('/api/hives')
      setReloadKey(key => key + 1)
    },
  }
}

// ??? Single Hive (polls so device connectivity/status stays fresh) ??????????
export function useHive(hiveId: string | undefined, options?: { refreshMs?: number }) {
  const [data, setData] = useState<Hive | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [refreshKey, setRefreshKey] = useState(0)
  const refreshMs = options?.refreshMs ?? 0

  useEffect(() => {
    let cancelled = false
    let inFlight = false

    if (!hiveId || !isUuid(hiveId)) {
      setData(null)
      setError(null)
      setLoading(false)
      return
    }

    const load = (showLoading: boolean) => {
      if (inFlight) return
      inFlight = true
      if (showLoading) setLoading(true)
      setError(null)
      apiClient.get<HiveDto>(`/api/hives/${encodeURIComponent(hiveId)}`)
        .then(response => { if (!cancelled) setData(toUiHive(response)) })
        .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
        .finally(() => { inFlight = false; if (!cancelled) setLoading(false) })
    }

    load(true)
    const timer = refreshMs > 0 ? window.setInterval(() => load(false), refreshMs) : null
    return () => { cancelled = true; if (timer) window.clearInterval(timer) }
  }, [hiveId, refreshKey, refreshMs])

  return { data, loading, error, reload: () => setRefreshKey(k => k + 1) }
}

// ??? Latest Sensor Reading (polls so latest reading/status stays fresh) ?????
export function useLatestReading(hiveId: string | undefined, options?: { refreshMs?: number }) {
  const [data, setData] = useState<LiveReading | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [refreshKey, setRefreshKey] = useState(0)
  const refreshMs = options?.refreshMs ?? 0

  useEffect(() => {
    let cancelled = false
    let inFlight = false

    if (!hiveId || !isUuid(hiveId)) {
      setData(null)
      setError(null)
      setLoading(false)
      return
    }

    const load = (showLoading: boolean) => {
      if (inFlight) return
      inFlight = true
      if (showLoading) setLoading(true)
      setError(null)
      apiClient.get<HiveDto>(`/api/hives/${encodeURIComponent(hiveId)}`)
        .then(response => {
          if (cancelled) return
          setData(response.latest_reading ? toLiveReading(response.latest_reading, hiveId) : null)
        })
        .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
        .finally(() => { inFlight = false; if (!cancelled) setLoading(false) })
    }

    load(true)
    const timer = refreshMs > 0 ? window.setInterval(() => load(false), refreshMs) : null
    return () => { cancelled = true; if (timer) window.clearInterval(timer) }
  }, [hiveId, refreshKey, refreshMs])

  return { data, loading, error, reload: () => setRefreshKey(k => k + 1) }
}

export function recalibrateHiveWeight(hiveId: string, weightKg: number, reason?: string) {
  return apiClient.post<HiveWeightStateDto>(
    `/api/hives/${encodeURIComponent(hiveId)}/weight/recalibrate`,
    { weight_kg: weightKg, reason: reason ?? null },
  )
}

export function useHiveWeight(hiveId: string | undefined) {
  const [data, setData] = useState<HiveWeightStateDto | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [refreshKey, setRefreshKey] = useState(0)

  useEffect(() => {
    let cancelled = false

    if (!hiveId || !isUuid(hiveId)) {
      setData(null)
      setError(null)
      setLoading(false)
      return
    }

    setLoading(true)
    setError(null)
    apiClient.get<HiveWeightStateDto>(`/api/hives/${encodeURIComponent(hiveId)}/weight`)
      .then(response => { if (!cancelled) setData(response) })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [hiveId, refreshKey])

  return { data, loading, error, reload: () => setRefreshKey(key => key + 1) }
}

export function useSensorReadings(hiveId: string | undefined, days: number) {
  const [data, setData] = useState<LiveReading[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false
    const cutoff = new Date()
    cutoff.setDate(cutoff.getDate() - days)

    if (!hiveId || !isUuid(hiveId)) {
      setData([])
      setError(null)
      setLoading(false)
      return
    }

    setLoading(true)
    setError(null)
    // 144 ten-minute buckets per day; the API caps the range at 4320 points.
    const limit = Math.min(4320, Math.max(1, Math.ceil(days * 144)))
    apiClient.get<TelemetryResponse>(`/api/hives/${encodeURIComponent(hiveId)}/telemetry`, {
      from: cutoff.toISOString(),
      to: new Date().toISOString(),
      limit,
    })
      .then(response => {
        if (cancelled) return
        setData(response.points.map(point => toLiveReading(point, hiveId)))
      })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [hiveId, days])

  return { data, loading, error }
}

// ─── Hive Openings ────────────────────────────────────────────────────────────
export function useHiveOpenings(hiveId?: string) {
  const [data, setData] = useState<HiveOpening[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false

    if (hiveId && !isUuid(hiveId)) {
      setData([])
      setError(null)
      setLoading(false)
      return
    }

    setLoading(true)
    setError(null)

    const fetchOpenings = async (): Promise<HiveOpening[]> => {
      if (hiveId) {
        const response = await apiClient.get<HiveOpeningsResponse>(
          `/api/hives/${encodeURIComponent(hiveId)}/openings`,
          { limit: 50 },
        )
        return response.openings.map(toUiOpening)
      }

      // The API exposes openings per hive only; "All Hives" combines those reads.
      const hives = await apiClient.get<HivesResponse>('/api/hives')
      const responses = await Promise.all(hives.hives.map(hive =>
        apiClient.get<HiveOpeningsResponse>(`/api/hives/${encodeURIComponent(hive.id)}/openings`, { limit: 50 }),
      ))
      return responses.flatMap(response => response.openings.map(toUiOpening))
    }

    fetchOpenings()
      .then(openings => {
        if (cancelled) return
        setData(openings.sort((a, b) => new Date(b.opened_at).getTime() - new Date(a.opened_at).getTime()))
      })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [hiveId])

  return { data, loading, error }
}

// ─── AI Insights ──────────────────────────────────────────────────────────────
// Kept as an explicit empty state. Advisory model output is now read from the
// hive observations endpoint; no AI result is inferred from telemetry.
export function useAIInsights(_hiveId?: string) {
  return { data: [] as AIInsight[], loading: false, error: null as string | null }
}

// ─── Advisory hive observations ───────────────────────────────────────────────
export function useHiveObservations(hiveId?: string) {
  const valid = Boolean(hiveId && isUuid(hiveId))
  const [data, setData] = useState<HiveObservationDto[]>([])
  const [loading, setLoading] = useState(valid)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false

    if (!valid) {
      Promise.resolve().then(() => {
        if (cancelled) return
        setData([])
        setError(hiveId ? 'Invalid hive ID.' : null)
        setLoading(false)
      })
      return () => { cancelled = true }
    }

    apiClient.get<HiveObservationsResponse>(`/api/hives/${encodeURIComponent(hiveId!)}/observations`)
      .then(response => {
        if (cancelled) return
        setData([...(response.observations ?? [])].sort(
          (a, b) => new Date(b.observed_at).getTime() - new Date(a.observed_at).getTime(),
        ))
      })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [hiveId, valid])

  return { data, loading, error }
}

// ─── Honey batches ────────────────────────────────────────────────────────────
export function createHive(body: CreateHiveRequest): Promise<HiveDto> {
  return apiClient.post<HiveDto>('/api/hives', body)
}

export function useBatches() {
  const [data, setData] = useState<BatchSummaryDto[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false

    apiClient.get<BatchesResponse>('/api/batches')
      .then(response => { if (!cancelled) setData(response.batches ?? []) })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [])

  return { data, loading, error }
}

export function useBatchDetail(batchId?: string) {
  const valid = Boolean(batchId && isUuid(batchId))
  const [data, setData] = useState<BatchDetailDto | null>(null)
  const [loading, setLoading] = useState(valid)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false

    if (!valid) {
      Promise.resolve().then(() => {
        if (cancelled) return
        setData(null)
        setError(batchId ? 'Invalid batch ID.' : null)
        setLoading(false)
      })
      return () => { cancelled = true }
    }

    apiClient.get<BatchDetailDto>(`/api/batches/${encodeURIComponent(batchId!)}`)
      .then(response => {
        if (cancelled) return
        setData({
          ...response,
          harvests: response.harvests ?? [],
          events: response.events ?? [],
          quality: {
            screenings: response.quality?.screenings ?? [],
            tests: response.quality?.tests ?? [],
          },
          blockchain: response.blockchain ?? null,
        })
      })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [batchId, valid])

  return { data, loading, error }
}

/** Public verification reads only approved fields from an unauthenticated route. */
export function usePublicVerification(batchCode?: string) {
  const code = batchCode?.trim()
  const [data, setData] = useState<PublicVerificationDto | null>(null)
  const [loading, setLoading] = useState(Boolean(code))
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false

    if (!code) {
      Promise.resolve().then(() => {
        if (cancelled) return
        setData(null)
        setError('Invalid verification code.')
        setLoading(false)
      })
      return () => { cancelled = true }
    }

    apiClient.get<PublicVerificationDto>(`/api/public/verify/${encodeURIComponent(code)}`)
      .then(response => { if (!cancelled) setData(response) })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [code])

  return { data, loading, error }
}

// ─── Dashboard KPIs ───────────────────────────────────────────────────────────
export function useDashboardKPIs() {
  const { selectedApiaryId } = useApiary()
  const { data: hives } = useHives()
  const [data, setData] = useState({
    totalApiaries: 0,
    totalHives: 0,
    healthyHives: 0,
    warningHives: 0,
    criticalHives: 0,
    activeBatches: 0,
    harvestReady: 0,
    verifiedBatches: 0,
  })
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false
    setLoading(true)
    setError(null)

    if (selectedApiaryId) {
      const scoped = hives.filter(hive => hive.apiary_id === selectedApiaryId && !hive.is_sample)
      setData(previous => ({
        ...previous,
        totalApiaries: 1,
        totalHives: scoped.length,
        healthyHives: scoped.filter(hive => hive.status === 'healthy').length,
        warningHives: scoped.filter(hive => hive.status === 'warning').length,
        criticalHives: scoped.filter(hive => hive.status === 'critical').length,
      }))
      setLoading(false)
      return () => { cancelled = true }
    }

    // Hive/device KPIs come from the ownership-scoped backend summary.
    // Batch KPIs stay unset until an authorized aggregate endpoint exists.
    apiClient.get<HiveSummaryDto>('/api/hives/summary')
      .then(summary => {
        if (cancelled) return
        setData(previous => ({
          ...previous,
          totalApiaries: summary.total_apiaries,
          totalHives: summary.total_hives,
          healthyHives: summary.healthy_hives,
          warningHives: summary.warning_hives,
          criticalHives: summary.critical_hives,
        }))
      })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [selectedApiaryId, hives])

  return { data, loading, error }
}

// ─── Harvest goals and farmer-confirmed sessions ────────────────────────────
export function useHarvestGoal(hiveId: string | undefined, externalRefreshKey = 0) {
  const [data, setData] = useState<HarvestGoalProgressResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    let cancelled = false
    if (!hiveId || !isUuid(hiveId)) {
      setData(null)
      setError(null)
      setLoading(false)
      return
    }
    setLoading(true)
    setError(null)
    apiClient.get<HarvestGoalProgressResponse>(`/api/hives/${encodeURIComponent(hiveId)}/harvest-goal`)
      .then(response => { if (!cancelled) setData(response) })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })
    return () => { cancelled = true }
  }, [hiveId, reloadKey, externalRefreshKey])

  return {
    data,
    loading,
    error,
    reload: () => setReloadKey(key => key + 1),
  }
}

export function saveHarvestGoal(hiveId: string, body: HarvestGoalUpsertRequest) {
  return apiClient.put<HarvestGoalProgressResponse>(
    `/api/hives/${encodeURIComponent(hiveId)}/harvest-goal`, body)
}

export function resetHarvestBaseline(hiveId: string, body: HarvestBaselineResetRequest = {}) {
  return apiClient.post<HarvestGoalProgressResponse>(
    `/api/hives/${encodeURIComponent(hiveId)}/harvest-goal/reset-baseline`, body)
}

export function startHarvestFromGoal(hiveId: string) {
  return apiClient.post<StartHarvestResponse>(
    `/api/hives/${encodeURIComponent(hiveId)}/harvest-goal/start-harvest`, {})
}

export function useHarvestSession(sessionId: string | undefined) {
  const [data, setData] = useState<HarvestSessionResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    let cancelled = false
    if (!sessionId || !isUuid(sessionId)) {
      setData(null)
      setError('Invalid harvest session.')
      setLoading(false)
      return
    }
    setLoading(true)
    setError(null)
    apiClient.get<HarvestSessionResponse>(`/api/harvest-sessions/${encodeURIComponent(sessionId)}`)
      .then(response => { if (!cancelled) setData(response) })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })
    return () => { cancelled = true }
  }, [sessionId, reloadKey])

  return {
    data,
    loading,
    error,
    reload: () => setReloadKey(key => key + 1),
  }
}

export function submitHarvestFinalWeight(sessionId: string, finalWeightKg: number) {
  return apiClient.post<{ estimated_harvest_kg: number }>(
    `/api/harvest-sessions/${encodeURIComponent(sessionId)}/final-weight`, { final_weight_kg: finalWeightKg })
}

export function confirmHarvestSession(
  sessionId: string,
  confirmedQuantityKg: number,
  correctionReason: string | null,
) {
  return apiClient.post<HarvestConfirmationResponse>(
    `/api/harvest-sessions/${encodeURIComponent(sessionId)}/confirm`, {
      confirmed_quantity_kg: confirmedQuantityKg,
      correction_reason: correctionReason,
    })
}

export function rejectHarvestSession(sessionId: string, reason: string) {
  return apiClient.post<{ status: string }>(
    `/api/harvest-sessions/${encodeURIComponent(sessionId)}/reject`, { reason })
}

export function cancelHarvestSession(sessionId: string, reason: string) {
  return apiClient.post<{ status: string }>(
    `/api/harvest-sessions/${encodeURIComponent(sessionId)}/cancel`, { reason })
}

// ─── Realtime hook ────────────────────────────────────────────────────────────
export function useRealtimeSensor(hiveId: string | undefined, onUpdate: (reading: SensorReading) => void) {
  useEffect(() => {
    if (!hiveId || !isUuid(hiveId)) return

    const channel = supabase
      .channel(`sensor_readings_${hiveId}`)
      .on('postgres_changes', {
        event: 'INSERT',
        schema: 'public',
        table: 'sensor_readings',
        filter: `hive_id=eq.${hiveId}`,
      }, (payload) => {
        onUpdate(payload.new as SensorReading)
      })
      .subscribe()

    return () => { supabase.removeChannel(channel) }
  }, [hiveId, onUpdate])
}
