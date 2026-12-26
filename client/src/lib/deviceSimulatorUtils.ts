export type SimMethod = 'GET' | 'POST'

export interface SimRequestLog {
  id: string
  at: string
  method: SimMethod
  path: string
  status: number | null
  ok: boolean
  durationMs: number
  requestHeaders: Record<string, string>
  requestBody: unknown
  responseBody: unknown
  networkError?: string
  label?: string
}

export interface SimFetchResult {
  status: number
  ok: boolean
  body: unknown
  text: string
  networkError?: string
}

const SENSITIVE_BODY_KEYS = [
  'setup_token',
  'device_token',
  'activation_secret',
  'physical_pin',
  'pin',
  'secret',
  'token',
]

const SENSITIVE_HEADER_PATTERN = /token|secret|authorization/i

export function redactBody(body: unknown): unknown {
  if (body === null || body === undefined || typeof body !== 'object') return body
  if (Array.isArray(body)) return body.map(redactBody)
  const clone: Record<string, unknown> = {}
  for (const [key, value] of Object.entries(body as Record<string, unknown>)) {
    clone[key] = SENSITIVE_BODY_KEYS.includes(key.toLowerCase()) ? '[redacted]' : redactBody(value)
  }
  return clone
}

export function redactHeaders(headers: Record<string, string>): Record<string, string> {
  const clone: Record<string, string> = {}
  for (const [key, value] of Object.entries(headers)) {
    clone[key] = SENSITIVE_HEADER_PATTERN.test(key) ? '[redacted]' : value
  }
  return clone
}

export function formatLogBody(body: unknown): string {
  if (body === null || body === undefined || body === '') return ''
  if (typeof body === 'string') return body
  try {
    return JSON.stringify(body, null, 2)
  } catch {
    return String(body)
  }
}

function apiErrorMessage(result: SimFetchResult): string {
  if (result.body && typeof result.body === 'object' && 'error' in result.body) {
    const value = (result.body as { error?: unknown }).error
    if (typeof value === 'string' && value.trim()) return value.trim()
  }
  return ''
}

/** Maps known provisioning/ingest failures to actionable simulator guidance. */
export function describeDeviceError(result: SimFetchResult, context: 'bootstrap' | 'status' | 'ingest'): string {
  if (result.networkError) return result.networkError
  const message = apiErrorMessage(result)
  if (result.status === 429) {
    return 'Rate limit reached (429). Wait for Retry-After before sending more requests.'
  }
  if (result.status === 401) {
    if (context === 'status' && /setup token/i.test(message)) {
      return 'Invalid setup token — it is single-use and expires. Bootstrap again or reset the simulator.'
    }
    if (context === 'ingest') {
      return 'Device token rejected (401). The sensor may have been removed from the hive or re-provisioned.'
    }
    if (context === 'bootstrap') {
      return `${message || 'Invalid device identity'} — check the device UID and factory secret, or seed a new simulated device.`
    }
    return `${message || 'Unauthorized'} — poll the status endpoint after the farmer completes PIN verification and hive assignment.`
  }
  if (result.status === 409) {
    return `${message || 'Conflict'} — this device already has an open provisioning session or is already connected. Generate a fresh device, or remove the sensor from the hive first.`
  }
  if (result.status === 403) {
    return `${message || 'Forbidden'} — the device may be revoked, retired, or missing a physical PIN configuration.`
  }
  if (result.status === 400) {
    return `${message || 'Invalid request'} — check the highlighted input values.`
  }
  return message || `Request failed (${result.status})`
}
