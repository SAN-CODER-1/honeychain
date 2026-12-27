import { useCallback, useEffect, useMemo } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { supabase } from '@/lib/supabase'
import { useApiary } from '@/contexts/ApiaryContext'
import * as apiClient from '@/lib/apiClient'
import { queryClient } from '@/lib/queryClient'
import { queryKeys } from '@/lib/queryKeys'
import type {
  Apiary, Hive, SensorReading, HiveOpening, AIInsight,
} from '@/lib/supabase'
import type {
  HiveDto, HivesResponse, LatestReadingDto, TelemetryPointDto, TelemetryResponse,
  HiveOpeningDto, HiveOpeningsResponse, HiveSummaryDto, ReadingSource,
  HiveObservationDto, HiveObservationsResponse,
  BatchSummaryDto, BatchesResponse, BatchDetailDto, PublicVerificationDto,
  CreateBlockchainRecordResponse,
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

// Stable empty references keep hook outputs referentially stable while loading;
// effects that depend on hook data must not rerun on every render.
const EMPTY_APIARIES: Apiary[] = []
const EMPTY_HIVES: Hive[] = []
const EMPTY_OPENINGS: HiveOpening[] = []
const EMPTY_READINGS: LiveReading[] = []
const EMPTY_OBSERVATIONS: HiveObservationDto[] = []
const EMPTY_BATCHES: BatchSummaryDto[] = []

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i

/** Never send non-UUID route parameters to the REST API. */
function isUuid(value?: string): value is string {
  return Boolean(value && UUID_PATTERN.test(value))
}

function fetchHiveDto(hiveId: string): Promise<HiveDto> {
  return apiClient.get<HiveDto>(`/api/hives/${encodeURIComponent(hiveId)}`)
}

function invalidateHive(hiveId?: string): Promise<void> {
  const tasks: Promise<void>[] = [queryClient.invalidateQueries({ queryKey: queryKeys.hives() })]
  if (hiveId) tasks.push(queryClient.invalidateQueries({ queryKey: queryKeys.hive(hiveId) }))
  return Promise.all(tasks).then(() => undefined)
}

function refetchActive(query: { refetch: () => Promise<unknown> }): void {
  void query.refetch()
}

function invalidateNotifications(): void {
  void queryClient.invalidateQueries({ queryKey: queryKeys.notifications() })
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
  const query = useQuery({
    queryKey: queryKeys.apiaries(),
    staleTime: 60_000,
    queryFn: async () => {
      // Ownership-scoped apiary list, including apiaries that do not have a hive yet.
      const response = await apiClient.get<ApiariesResponse>('/api/apiaries')
      return response.apiaries.map(apiary => ({
        id: apiary.id,
        name: apiary.name,
        location: apiary.location ?? '',
        description: apiary.description ?? '',
        created_at: apiary.created_at ?? '',
      }))
    },
  })

  return {
    data: query.data ?? EMPTY_APIARIES,
    loading: query.isPending,
    error: query.error ? apiClient.errorMessage(query.error) : null,
  }
}

// ─── Hives ────────────────────────────────────────────────────────────────────
export function useHives() {
  const { selectedApiaryId } = useApiary()
  const query = useQuery({
    queryKey: queryKeys.hives(),
    staleTime: 15_000,
    // Device connectivity changes server-side; poll so lists and dashboard cards update automatically.
    refetchInterval: 15_000,
    queryFn: async () => {
      const response = await apiClient.get<HivesResponse>('/api/hives')
      return response.hives.map(toUiHive)
    },
  })

  const all = query.data ?? EMPTY_HIVES
  const data = useMemo(
    () => (selectedApiaryId ? all.filter(hive => hive.apiary_id === selectedApiaryId) : all),
    [all, selectedApiaryId],
  )

  return {
    data,
    loading: query.isPending,
    error: query.error ? apiClient.errorMessage(query.error) : null,
    reload: () => refetchActive(query),
  }
}

// ??? Single Hive (polls so device connectivity/status stays fresh) ??????????
export function useHive(hiveId: string | undefined, options?: { refreshMs?: number }) {
  const valid = Boolean(hiveId && isUuid(hiveId))
  const refreshMs = options?.refreshMs ?? 0
  const query = useQuery({
    queryKey: queryKeys.hive(hiveId),
    queryFn: () => fetchHiveDto(hiveId!),
    enabled: valid,
    staleTime: 15_000,
    refetchInterval: valid && refreshMs > 0 ? refreshMs : false,
    select: toUiHive,
  })

  return {
    data: valid ? (query.data ?? null) : null,
    loading: valid ? query.isPending : false,
    error: query.error ? apiClient.errorMessage(query.error) : null,
    reload: () => refetchActive(query),
  }
}

// ??? Latest Sensor Reading (polls so latest reading/status stays fresh) ?????
export function useLatestReading(hiveId: string | undefined, options?: { refreshMs?: number }) {
  const valid = Boolean(hiveId && isUuid(hiveId))
  const refreshMs = options?.refreshMs ?? 0
  const selectReading = useCallback(
    (response: HiveDto) =>
      response.latest_reading ? toLiveReading(response.latest_reading, hiveId!) : null,
    [hiveId],
  )
  // Shares the raw hive request/cache with useHive to avoid duplicate requests.
  const query = useQuery({
    queryKey: queryKeys.hive(hiveId),
    queryFn: () => fetchHiveDto(hiveId!),
    enabled: valid,
    staleTime: 5_000,
    refetchInterval: valid && refreshMs > 0 ? refreshMs : false,
    select: selectReading,
  })

  return {
    data: valid ? (query.data ?? null) : null,
    loading: valid ? query.isPending : false,
    error: query.error ? apiClient.errorMessage(query.error) : null,
    reload: () => refetchActive(query),
  }
}

export function recalibrateHiveWeight(hiveId: string, weightKg: number, reason?: string) {
  return apiClient.post<HiveWeightStateDto>(
    `/api/hives/${encodeURIComponent(hiveId)}/weight/recalibrate`,
    { weight_kg: weightKg, reason: reason ?? null },
  ).then(result => {
    void invalidateHive(hiveId)
    invalidateNotifications()
    return result
  })
}

export function useHiveWeight(hiveId: string | undefined) {
  const valid = Boolean(hiveId && isUuid(hiveId))
  const query = useQuery({
    queryKey: queryKeys.hiveWeight(hiveId),
    queryFn: () => apiClient.get<HiveWeightStateDto>(`/api/hives/${encodeURIComponent(hiveId!)}/weight`),
    enabled: valid,
    staleTime: 5_000,
  })

  return {
    data: valid ? (query.data ?? null) : null,
    loading: valid ? query.isPending : false,
    error: query.error ? apiClient.errorMessage(query.error) : null,
    reload: () => refetchActive(query),
  }
}

export function useSensorReadings(hiveId: string | undefined, days: number) {
  const valid = Boolean(hiveId && isUuid(hiveId))
  const query = useQuery({
    queryKey: queryKeys.hiveTelemetry(hiveId, days),
    enabled: valid,
    staleTime: 30_000,
    queryFn: async () => {
      const cutoff = new Date()
      cutoff.setDate(cutoff.getDate() - days)
      // 144 ten-minute buckets per day; the API caps the range at 4320 points.
      const limit = Math.min(4320, Math.max(1, Math.ceil(days * 144)))
      const response = await apiClient.get<TelemetryResponse>(
        `/api/hives/${encodeURIComponent(hiveId!)}/telemetry`,
        { from: cutoff.toISOString(), to: new Date().toISOString(), limit },
      )
      return response.points.map(point => toLiveReading(point, hiveId!))
    },
  })

  return {
    data: valid ? (query.data ?? EMPTY_READINGS) : EMPTY_READINGS,
    loading: valid ? query.isPending : false,
    error: query.error ? apiClient.errorMessage(query.error) : null,
  }
}

// ─── Hive Openings ────────────────────────────────────────────────────────────
export function useHiveOpenings(hiveId?: string) {
  const valid = !hiveId || isUuid(hiveId)
  const query = useQuery({
    queryKey: queryKeys.hiveOpenings(hiveId),
    enabled: valid,
    staleTime: 60_000,
    queryFn: async (): Promise<HiveOpening[]> => {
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
      const openings = await fetchOpenings()
      return openings.sort((a, b) => new Date(b.opened_at).getTime() - new Date(a.opened_at).getTime())
    },
  })

  return {
    data: valid ? (query.data ?? EMPTY_OPENINGS) : EMPTY_OPENINGS,
    loading: valid ? query.isPending : false,
    error: query.error ? apiClient.errorMessage(query.error) : null,
  }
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
  const query = useQuery({
    queryKey: queryKeys.hiveObservations(hiveId),
    enabled: valid,
    staleTime: 60_000,
    queryFn: async () => {
      const response = await apiClient.get<HiveObservationsResponse>(
        `/api/hives/${encodeURIComponent(hiveId!)}/observations`,
      )
      return [...(response.observations ?? [])].sort(
        (a, b) => new Date(b.observed_at).getTime() - new Date(a.observed_at).getTime(),
      )
    },
  })

  return {
    data: valid ? (query.data ?? EMPTY_OBSERVATIONS) : EMPTY_OBSERVATIONS,
    loading: valid ? query.isPending : false,
    error: query.error
      ? apiClient.errorMessage(query.error)
      : (!valid && hiveId ? 'Invalid hive ID.' : null),
  }
}

// ─── Honey batches ────────────────────────────────────────────────────────────
export function createHive(body: CreateHiveRequest): Promise<HiveDto> {
  return apiClient.post<HiveDto>('/api/hives', body).then(result => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.hives() })
    void queryClient.invalidateQueries({ queryKey: queryKeys.apiaries() })
    invalidateNotifications()
    return result
  })
}

export function useBatches() {
  const query = useQuery({
    queryKey: queryKeys.batches(),
    staleTime: 30_000,
    queryFn: async () => {
      const response = await apiClient.get<BatchesResponse>('/api/batches')
      return response.batches ?? []
    },
  })

  return {
    data: query.data ?? EMPTY_BATCHES,
    loading: query.isPending,
    error: query.error ? apiClient.errorMessage(query.error) : null,
  }
}

export function useBatchDetail(batchId?: string, options?: { refreshMs?: number }) {
  const valid = Boolean(batchId && isUuid(batchId))
  const refreshMs = options?.refreshMs ?? 0
  const query = useQuery({
    queryKey: queryKeys.batch(batchId),
    enabled: valid,
    staleTime: refreshMs > 0 ? 5_000 : 30_000,
    refetchInterval: query => {
      if (!valid) return false
      if (refreshMs > 0) return refreshMs
      const status = (query.state.data?.blockchain?.status ?? '').toLowerCase()
      return status === 'pending' || status === 'submitted' ? 10_000 : false
    },
    queryFn: async (): Promise<BatchDetailDto> => {
      const response = await apiClient.get<BatchDetailDto>(
        `/api/batches/${encodeURIComponent(batchId!)}`,
      )
      return {
        ...response,
        harvests: response.harvests ?? [],
        events: response.events ?? [],
        quality: {
          screenings: response.quality?.screenings ?? [],
          tests: response.quality?.tests ?? [],
        },
        blockchain: response.blockchain ?? null,
      }
    },
  })

  return {
    data: valid ? (query.data ?? null) : null,
    loading: valid ? query.isPending : false,
    error: query.error
      ? apiClient.errorMessage(query.error)
      : (!valid && batchId ? 'Invalid batch ID.' : null),
  }
}

/** Queues a fresh hash snapshot of the batch for trusted blockchain anchoring. */
export function createBlockchainRecord(batchId: string) {
  return apiClient.post<CreateBlockchainRecordResponse>(
    `/api/batches/${encodeURIComponent(batchId)}/blockchain-records`, {},
  ).then(result => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.batch(batchId) })
    void queryClient.invalidateQueries({ queryKey: queryKeys.batches() })
    invalidateNotifications()
    return result
  })
}

/** Public verification reads only approved fields from an unauthenticated route. */
export function usePublicVerification(batchCode?: string) {
  const code = batchCode?.trim()
  const query = useQuery({
    queryKey: queryKeys.publicVerification(code),
    enabled: Boolean(code),
    // Verification is freshness-sensitive: keep only a short in-memory cache.
    staleTime: 15_000,
    queryFn: () => apiClient.get<PublicVerificationDto>(
      `/api/public/verify/${encodeURIComponent(code!)}`,
    ),
  })

  return {
    data: code ? (query.data ?? null) : null,
    loading: code ? query.isPending : false,
    error: query.error
      ? apiClient.errorMessage(query.error)
      : (!code ? 'Invalid verification code.' : null),
  }
}

// ─── Dashboard KPIs ───────────────────────────────────────────────────────────
export function useDashboardKPIs() {
  const { selectedApiaryId } = useApiary()
  const hivesQuery = useHives()
  const summaryQuery = useQuery({
    queryKey: queryKeys.hivesSummary(),
    enabled: !selectedApiaryId,
    staleTime: 10_000,
    queryFn: () => apiClient.get<HiveSummaryDto>('/api/hives/summary'),
  })

  const scoped = selectedApiaryId
    ? hivesQuery.data.filter(hive => hive.apiary_id === selectedApiaryId && !hive.is_sample)
    : []
  const summary = summaryQuery.data
  const data = {
    totalApiaries: selectedApiaryId ? 1 : (summary?.total_apiaries ?? 0),
    totalHives: selectedApiaryId ? scoped.length : (summary?.total_hives ?? 0),
    healthyHives: selectedApiaryId
      ? scoped.filter(hive => hive.status === 'healthy').length
      : (summary?.healthy_hives ?? 0),
    warningHives: selectedApiaryId
      ? scoped.filter(hive => hive.status === 'warning').length
      : (summary?.warning_hives ?? 0),
    criticalHives: selectedApiaryId
      ? scoped.filter(hive => hive.status === 'critical').length
      : (summary?.critical_hives ?? 0),
    activeBatches: 0,
    harvestReady: 0,
    verifiedBatches: 0,
  }
  const loading = selectedApiaryId ? hivesQuery.loading : summaryQuery.isPending
  const error = selectedApiaryId
    ? hivesQuery.error
    : (summaryQuery.error ? apiClient.errorMessage(summaryQuery.error) : null)

  return { data, loading, error }
}

// ─── Harvest goals and farmer-confirmed sessions ────────────────────────────
export function useHarvestGoal(hiveId: string | undefined, externalRefreshKey = 0) {
  const valid = Boolean(hiveId && isUuid(hiveId))
  const client = useQueryClient()
  const query = useQuery({
    queryKey: queryKeys.harvestGoal(hiveId),
    enabled: valid,
    staleTime: 5_000,
    queryFn: () => apiClient.get<HarvestGoalProgressResponse>(
      `/api/hives/${encodeURIComponent(hiveId!)}/harvest-goal`,
    ),
  })

  useEffect(() => {
    if (valid && externalRefreshKey > 0) {
      void client.invalidateQueries({ queryKey: queryKeys.harvestGoal(hiveId) })
    }
  }, [client, externalRefreshKey, hiveId, valid])

  return {
    data: valid ? (query.data ?? null) : null,
    loading: valid ? query.isPending : false,
    error: query.error ? apiClient.errorMessage(query.error) : null,
    reload: () => refetchActive(query),
  }
}

export function saveHarvestGoal(hiveId: string, body: HarvestGoalUpsertRequest) {
  return apiClient.put<HarvestGoalProgressResponse>(
    `/api/hives/${encodeURIComponent(hiveId)}/harvest-goal`, body)
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.harvestGoal(hiveId) })
      void queryClient.invalidateQueries({ queryKey: queryKeys.hive(hiveId) })
      invalidateNotifications()
      return result
    })
}

export function resetHarvestBaseline(hiveId: string, body: HarvestBaselineResetRequest = {}) {
  return apiClient.post<HarvestGoalProgressResponse>(
    `/api/hives/${encodeURIComponent(hiveId)}/harvest-goal/reset-baseline`, body)
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.harvestGoal(hiveId) })
      void queryClient.invalidateQueries({ queryKey: queryKeys.hive(hiveId) })
      invalidateNotifications()
      return result
    })
}

export function startHarvestFromGoal(hiveId: string) {
  return apiClient.post<StartHarvestResponse>(
    `/api/hives/${encodeURIComponent(hiveId)}/harvest-goal/start-harvest`, {})
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.hives() })
      invalidateNotifications()
      return result
    })
}

export function useHarvestSession(sessionId: string | undefined) {
  const valid = Boolean(sessionId && isUuid(sessionId))
  const query = useQuery({
    queryKey: queryKeys.harvestSession(sessionId),
    enabled: valid,
    staleTime: 5_000,
    queryFn: () => apiClient.get<HarvestSessionResponse>(
      `/api/harvest-sessions/${encodeURIComponent(sessionId!)}`,
    ),
  })

  return {
    data: valid ? (query.data ?? null) : null,
    loading: valid ? query.isPending : false,
    error: query.error
      ? apiClient.errorMessage(query.error)
      : (!valid ? (sessionId ? 'Invalid harvest session.' : null) : null),
    reload: () => refetchActive(query),
  }
}

export function submitHarvestFinalWeight(sessionId: string, finalWeightKg: number) {
  return apiClient.post<{ estimated_harvest_kg: number }>(
    `/api/harvest-sessions/${encodeURIComponent(sessionId)}/final-weight`, { final_weight_kg: finalWeightKg })
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.harvestSession(sessionId) })
      return result
    })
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
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.harvestSession(sessionId) })
      void queryClient.invalidateQueries({ queryKey: queryKeys.batches() })
      void queryClient.invalidateQueries({ queryKey: queryKeys.hives() })
      invalidateNotifications()
      return result
    })
}

export function rejectHarvestSession(sessionId: string, reason: string) {
  return apiClient.post<{ status: string }>(
    `/api/harvest-sessions/${encodeURIComponent(sessionId)}/reject`, { reason })
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.harvestSession(sessionId) })
      void queryClient.invalidateQueries({ queryKey: queryKeys.hives() })
      invalidateNotifications()
      return result
    })
}

export function cancelHarvestSession(sessionId: string, reason: string) {
  return apiClient.post<{ status: string }>(
    `/api/harvest-sessions/${encodeURIComponent(sessionId)}/cancel`, { reason })
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.harvestSession(sessionId) })
      void queryClient.invalidateQueries({ queryKey: queryKeys.hives() })
      invalidateNotifications()
      return result
    })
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
