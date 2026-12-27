/**
 * Central TanStack Query keys. Prefix-based invalidation is intentional:
 * invalidating ['hives'] refreshes every hive list/detail/telemetry query,
 * and invalidating ['batches'] refreshes both the list and detail views.
 */
export const queryKeys = {
  apiaries: () => ['apiaries'] as const,
  hives: () => ['hives'] as const,
  hive: (hiveId: string | undefined) => ['hives', hiveId] as const,
  hiveWeight: (hiveId: string | undefined) => ['hives', hiveId, 'weight'] as const,
  hiveTelemetry: (hiveId: string | undefined, days: number) =>
    ['hives', hiveId, 'telemetry', days] as const,
  hiveOpenings: (hiveId: string | undefined) =>
    ['hives', hiveId ?? 'all', 'openings'] as const,
  hiveObservations: (hiveId: string | undefined) =>
    ['hives', hiveId, 'observations'] as const,
  harvestGoal: (hiveId: string | undefined) =>
    ['hives', hiveId, 'harvest-goal'] as const,
  hivesSummary: () => ['hives', 'summary'] as const,
  batches: () => ['batches'] as const,
  batch: (batchId: string | undefined) => ['batches', batchId] as const,
  harvestSession: (sessionId: string | undefined) =>
    ['harvest-sessions', sessionId] as const,
  publicVerification: (code: string | undefined) =>
    ['public-verify', code] as const,
  discoveredDevices: () => ['device-provisioning', 'discovered'] as const,
  deviceHistory: (deviceId: string | undefined) =>
    ['devices', deviceId, 'history'] as const,
  profile: () => ['me'] as const,
  notifications: () => ['notifications'] as const,
} as const
