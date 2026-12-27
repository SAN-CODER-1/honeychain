// Wire types for the Spring Boot REST API (snake_case). These describe the
// backend contract only; UI-facing types remain in src/lib/supabase.ts and the
// hooks are responsible for adapting DTOs into the shape the UI consumes.

export type ReadingSource = 'aggregate' | 'raw' | 'manual_reconciliation' | 'harvest_adjustment'

export interface LatestReadingDto {
  recorded_at: string
  temperature: number | null
  humidity: number | null
  weight: number | null
  door_open: boolean | null
  source: ReadingSource
}

export interface HiveDto {
  id: string
  hive_code: string
  name: string
  apiary_id: string
  apiary_name: string
  status: string
  location: string | null
  installed_at: string | null
  device_id: string | null
  device_status: string | null
  last_seen_at: string | null
  last_heartbeat_at?: string | null
  last_telemetry_at?: string | null
  latest_reading: LatestReadingDto | null
  is_sample: boolean
}

export interface DeviceEventDto {
  id: string
  device_id: string | null
  device_uid: string | null
  hive_id: string | null
  event_type: string
  event_time: string | null
  recorded_at: string | null
  source: string
  severity: string
  message: string | null
  metadata?: Record<string, unknown>
}

export interface DeviceEventsResponse {
  events: DeviceEventDto[]
  limit: number
  offset: number
}

export interface HivesResponse {
  hives: HiveDto[]
}

export interface TelemetryPointDto {
  recorded_at: string
  temperature: number | null
  humidity: number | null
  weight: number | null
  sample_count: number | null
  source: ReadingSource
}

export interface TelemetryResponse {
  hive_id: string
  points: TelemetryPointDto[]
  truncated: boolean
}

export interface HiveOpeningDto {
  id: string
  hive_id: string
  reason: string
  opened_at: string
  closed_at: string | null
  duration_minutes: number | null
}

export interface HiveOpeningsResponse {
  openings: HiveOpeningDto[]
}

export interface CreateHiveRequest {
  apiary_id: string
  hive_code: string
  name: string
  status?: string
  hive_type?: string
  installation_date?: string | null
  notes?: string | null
  max_capacity_kg?: number | null
}

export interface ApiaryDto {
  id: string
  name: string
  description: string | null
  location: string | null
  created_at: string
}

export interface ApiariesResponse {
  apiaries: ApiaryDto[]
}

export interface HiveSummaryDto {
  total_apiaries: number
  total_hives: number
  healthy_hives: number
  warning_hives: number
  critical_hives: number
  devices_total: number
  devices_active: number
  stale_hives: number
}

export interface ApiErrorBody {
  error: string
}

// ─── ESP32 discovery and claim (farmer-facing fields only) ───────────────────
export interface DiscoveredDeviceDto {
  display_label: string
  model: string
  status: string
  discovered_at: string
  expires_at: string
}

export interface DiscoveredDevicesResponse {
  devices: DiscoveredDeviceDto[]
}

export interface VerifyDevicePinRequest {
  display_label: string
  pin: string
}

export interface VerifyDevicePinResponse {
  status: string
  display_label: string
  expires_at: string
  message: string
}

export interface ClaimDeviceRequest {
  display_label: string
  hive_id: string
  device_name?: string
}

export interface ClaimDeviceResponse {
  status: string
  display_label: string
  hive_name: string
  message: string
}

// ─── Advisory hive observations ───────────────────────────────────────────────
export interface HiveObservationDto {
  id: string
  hive_id: string
  observation_type: string
  bee_count: number | null
  queen_detected: boolean | null
  confidence: number | null
  model_version: string
  advisory: boolean
  observed_at: string
  is_sample: boolean
}

export interface HiveObservationsResponse {
  observations: HiveObservationDto[]
}

export interface HiveWeightStateDto {
  hive_id: string
  max_capacity_kg: number | null
  current_weight_kg: number | null
  baseline_weight_kg: number | null
  harvested_weight_kg: number | null
  weight_updated_at: string | null
  weight_source: string | null
}

// ─── Honey batches ────────────────────────────────────────────────────────────
export interface BatchSummaryDto {
  id: string
  batch_code: string
  public_id: string
  status: string
  total_quantity_kg: number | null
  created_at: string
  updated_at: string
  is_sample: boolean
  source_hive_id: string | null
  source_hive_code: string | null
  harvest_date: string | null
  quality_status: string | null
  blockchain_status: string
  qr_status: string
}

export interface BatchesResponse {
  batches: BatchSummaryDto[]
}

export interface BatchHarvestDto {
  harvest_code: string
  hive_code: string | null
  harvest_date: string | null
  quantity_kg: number | null
}

export interface BatchEventDto {
  event_type: string
  description: string
  source: string | null
  occurred_at: string
}

export interface BatchQualityDto {
  screenings?: Array<Record<string, unknown>> | null
  tests?: Array<Record<string, unknown>> | null
}

export interface BatchBlockchainDto {
  status: string
  data_hash: string | null
  hash_algorithm: string | null
  snapshot_version: string | number | null
  verified: boolean
  network?: string | null
  contract_address?: string | null
  transaction_hash?: string | null
  block_number?: number | null
  confirmations?: number | null
  submitted_at?: string | null
  verified_at?: string | null
  error_message?: string | null
  reason?: string | null
}

export interface CreateBlockchainRecordResponse {
  blockchain_record_id: string
  data_hash: string
  snapshot_version: number
  status: 'queued' | 'existing' | string
}

export interface BatchDetailDto extends BatchSummaryDto {
  harvests?: BatchHarvestDto[] | null
  events?: BatchEventDto[] | null
  quality?: BatchQualityDto | null
  blockchain?: BatchBlockchainDto | null
}

// ─── Public verification ──────────────────────────────────────────────────────
export interface PublicVerificationOriginDto {
  apiary_name: string | null
  hive_code: string | null
  location: string | null
}

export interface PublicVerificationEventDto {
  event_type: string
  description: string
  occurred_at: string
}

export interface PublicBlockchainDto {
  status: string
  data_hash: string | null
  hash_algorithm: string | null
  snapshot_version: number | null
  verified: boolean
  network: string | null
  contract_address: string | null
  transaction_hash: string | null
  block_number: number | null
  confirmations: number | null
  verified_at: string | null
  reason: string | null
}

export interface PublicVerificationDto {
  batch_code: string
  public_id: string
  status: string
  harvest_date: string | null
  quantity_kg: number | null
  origin: PublicVerificationOriginDto
  events: PublicVerificationEventDto[]
  blockchain_status: string
  is_sample: boolean
  blockchain?: PublicBlockchainDto | null
}

// ─── Harvest goals (estimated accumulation, not harvested quantity) ──────────
export interface HarvestGoalDto {
  id: string
  hive_id: string
  target_kg: number
  baseline_kg: number
  baseline_recorded_at: string
  status: 'active' | 'completed' | 'cancelled'
  smoothed_weight_kg: number | null
  weight_recorded_at: string | null
  weight_source: ReadingSource | null
  weight_sample_count: number | null
  estimated_increase_kg: number | null
  progress_percent: number | null
  state: string
  message: string
  harvest_recommended: boolean
  goal_reached: boolean
  active_session_id: string | null
  created_at: string
  updated_at: string
}

export interface HarvestGoalEventDto {
  threshold_percent: 95 | 100
  progress_percent: number
  estimated_increase_kg: number
  smoothed_weight_kg: number
  notified_at: string
}

export interface HarvestGoalProgressResponse {
  goal: HarvestGoalDto | null
  notifications: HarvestGoalEventDto[]
}

export interface HarvestGoalUpsertRequest {
  target_kg: number
  baseline_kg?: number | null
}

export interface HarvestBaselineResetRequest {
  baseline_kg?: number | null
}

export interface StartHarvestResponse {
  session_id: string
  hive_id: string
  goal_id: string
  target_kg: number
  baseline_kg: number
  smoothed_weight_kg: number
  estimated_increase_kg: number
  progress_percent: number
}

// ─── Farmer-confirmed harvest session ────────────────────────────────────────
export interface HarvestSessionRecordDto {
  id: string
  hive_id: string
  device_id: string
  status: string
  initial_weight_kg: number
  final_weight_kg: number | null
  estimated_harvest_kg: number | null
  confirmed_harvest_kg: number | null
  goal_id: string | null
  baseline_kg: number | null
  smoothed_weight_kg: number | null
  estimated_increase_kg: number | null
  target_kg: number | null
  started_at: string
  weight_detected_at: string | null
  confirmed_at: string | null
  correction_reason: string | null
  rejection_reason: string | null
  notes: string | null
  created_at: string
  updated_at: string
}

export interface HarvestSessionEventDto {
  id: string | null
  session_id: string | null
  event_type: string
  actor_id: string | null
  event_data: Record<string, unknown> | null
  occurred_at: string
  created_at: string
}

export interface HarvestSessionResponse {
  session: HarvestSessionRecordDto
  events: HarvestSessionEventDto[]
}

export interface HarvestConfirmationResponse {
  harvest_id: string
  batch_id: string
}

// ─── Dashboard notifications ──────────────────────────────────────────────────
export type NotificationSeverity = 'critical' | 'warning' | 'success' | 'info'

export interface NotificationItemDto {
  id: string
  type: string
  severity: NotificationSeverity | string
  title: string
  message: string
  action_url: string | null
  created_at: string
}

export interface NotificationsResponse {
  notifications: NotificationItemDto[]
}
