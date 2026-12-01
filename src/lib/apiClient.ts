import { supabase } from '@/lib/supabase'
import type { ApiErrorBody } from '@/types/api'

const rawApiBaseUrl = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.trim()
const API_BASE_URL = (rawApiBaseUrl
  ? rawApiBaseUrl.replace(/\/$/, '')
  : (typeof window !== 'undefined' ? window.location.origin : 'http://localhost:8080'))

const REQUEST_TIMEOUT_MS = 10000

export type QueryParams = Record<string, string | number | boolean | null | undefined>

type RequestOptions = {
  params?: QueryParams
  body?: unknown
}

export class ApiError extends Error {
  readonly status: number

  constructor(status: number, message: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

async function getAccessToken(): Promise<string | null> {
  const { data } = await supabase.auth.getSession()
  return data.session?.access_token ?? null
}

async function request<T>(method: 'GET' | 'POST' | 'PUT', path: string, options: RequestOptions = {}): Promise<T> {
  const base = path.startsWith('http://') || path.startsWith('https://')
    ? path
    : `${API_BASE_URL}${path.startsWith('/') ? '' : '/'}${path}`
  const url = new URL(base)

  if (options.params) {
    Object.entries(options.params).forEach(([key, value]) => {
      if (value !== null && value !== undefined) url.searchParams.set(key, String(value))
    })
  }

  let token: string | null
  try {
    token = await getAccessToken()
  } catch (err) {
    const message = err instanceof Error ? err.message : 'Unable to read session'
    throw new ApiError(0, `Authentication error: ${message}`)
  }

  const headers: HeadersInit = { 'Content-Type': 'application/json' }
  if (token) headers.Authorization = `Bearer ${token}`

  let response: Response
  try {
    response = await fetch(url.toString(), {
      method,
      headers,
      ...(options.body !== undefined ? { body: JSON.stringify(options.body) } : {}),
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    })
  } catch (err) {
    if (err instanceof DOMException && err.name === 'TimeoutError') {
      throw new ApiError(0, `Request timed out after ${REQUEST_TIMEOUT_MS / 1000}s`)
    }
    const message = err instanceof Error ? err.message : 'Unknown network error'
    throw new ApiError(0, `Network error: ${message}`)
  }

  if (!response.ok) {
    let message = `Request failed (${response.status})`
    try {
      const body = await response.json() as ApiErrorBody
      if (typeof body?.error === 'string' && body.error.trim()) message = body.error
    } catch {
      // Non-JSON error bodies fall back to the status-based message.
    }
    throw new ApiError(response.status, message)
  }

  if (response.status === 204) return undefined as T
  return await response.json() as T
}

/**
 * The only browser REST client for the Spring Boot API. It reads the Supabase
 * session (never a service-role key) and sends it as a bearer token.
 */
export function get<T>(path: string, params?: QueryParams): Promise<T> {
  return request<T>('GET', path, { params })
}

/** Authorized create/action calls. Secrets are never sent by browser code. */
export function post<T>(path: string, body: unknown): Promise<T> {
  return request<T>('POST', path, { body })
}

/** Authorized profile updates only; callers must not send role/id/email. */
export function put<T>(path: string, body: unknown): Promise<T> {
  return request<T>('PUT', path, { body })
}

export function errorMessage(err: unknown): string {
  if (err instanceof Error && err.message) return err.message
  return 'Unable to load data. Please try again.'
}
