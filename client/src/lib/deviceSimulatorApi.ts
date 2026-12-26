import { API_BASE_URL, post } from '@/lib/apiClient'
import type { SimFetchResult, SimMethod } from '@/lib/deviceSimulatorUtils'

export { describeDeviceError, formatLogBody, redactBody, redactHeaders } from '@/lib/deviceSimulatorUtils'
export type { SimFetchResult, SimMethod, SimRequestLog } from '@/lib/deviceSimulatorUtils'

/**
 * Browser-side stand-in for the ESP32 firmware.
 *
 * Every call here is a real HTTP request to the same provisioning and ingest
 * endpoints the device uses. Nothing is written directly to the database and no
 * privileged credentials are present in the browser. Tokens are kept only in
 * component/session state and are always redacted before being written to the
 * request log.
 */
export const DEVICE_SIMULATOR_ENABLED =
  import.meta.env.DEV || import.meta.env.VITE_ENABLE_DEVICE_SIMULATOR === 'true'

export interface SeedFactoryDeviceRequest {
  model?: string
}

export interface SeedFactoryDeviceResponse {
  device_uid: string
  activation_secret: string
  physical_pin: string
  model: string
  status: string
  message: string
}

/** Seeds a factory device through the local-only backend helper (authenticated dashboard JWT). */
export function seedSimulatedFactoryDevice(
  request: SeedFactoryDeviceRequest,
): Promise<SeedFactoryDeviceResponse> {
  return post<SeedFactoryDeviceResponse>('/api/dev/simulator/factory-devices', request)
}

const DEVICE_REQUEST_TIMEOUT_MS = 10_000

/**
 * Performs one raw device-facing request (no dashboard JWT — the simulated ESP32
 * authenticates with its own setup/device token headers).
 */
export async function callDeviceApi(
  method: SimMethod,
  path: string,
  options: { headers?: Record<string, string>; body?: unknown } = {},
): Promise<SimFetchResult> {
  const headers: Record<string, string> = {
    ...(options.body !== undefined ? { 'Content-Type': 'application/json' } : {}),
    ...(options.headers ?? {}),
  }
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), DEVICE_REQUEST_TIMEOUT_MS)
  try {
    const response = await fetch(`${API_BASE_URL}${path}`, {
      method,
      headers,
      ...(options.body !== undefined ? { body: JSON.stringify(options.body) } : {}),
      signal: controller.signal,
    })
    const text = await response.text()
    let body: unknown = null
    if (text) {
      try {
        body = JSON.parse(text)
      } catch {
        body = text
      }
    }
    return { status: response.status, ok: response.ok, body, text }
  } catch (err) {
    const networkError = err instanceof DOMException && err.name === 'AbortError'
      ? `Request timed out after ${DEVICE_REQUEST_TIMEOUT_MS / 1000}s`
      : 'Unable to reach the Honey Chain server. Check that the backend is running.'
    return { status: 0, ok: false, body: null, text: '', networkError }
  } finally {
    clearTimeout(timeout)
  }
}
