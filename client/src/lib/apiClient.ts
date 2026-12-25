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

export type ApiErrorKind = 'offline' | 'timeout' | 'network' | 'auth' | 'http'

export const NO_INTERNET_MESSAGE = 'No internet connection. Check your network and try again.'
export const SERVER_UNREACHABLE_MESSAGE = 'Unable to reach the Honey Chain server. Check your connection and try again.'

export class ApiError extends Error {
  readonly status: number
  readonly kind: ApiErrorKind

  constructor(status: number, message: string, kind: ApiErrorKind = 'http') {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.kind = kind
  }
}

function browserIsOffline(): boolean {
  return typeof navigator !== 'undefined' && navigator.onLine === false
}

async function getAccessToken(): Promise<string | null> {
  const { data } = await supabase.auth.getSession()
  return data.session?.access_token ?? null
}

async function request<T>(method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, options: RequestOptions = {}): Promise<T> {
  if (browserIsOffline()) {
    throw new ApiError(0, NO_INTERNET_MESSAGE, 'offline')
  }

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
    if (browserIsOffline()) throw new ApiError(0, NO_INTERNET_MESSAGE, 'offline')
    const message = err instanceof Error ? err.message : 'Unable to read session'
    throw new ApiError(0, `Authentication error: ${message}`, 'auth')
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
      throw new ApiError(0, `Request timed out after ${REQUEST_TIMEOUT_MS / 1000}s`, 'timeout')
    }
    if (browserIsOffline()) {
      throw new ApiError(0, NO_INTERNET_MESSAGE, 'offline')
    }
    const message = err instanceof Error ? err.message : ''
    if (err instanceof TypeError || /failed to fetch|networkerror|load failed|network request failed/i.test(message)) {
      throw new ApiError(0, SERVER_UNREACHABLE_MESSAGE, 'network')
    }
    throw new ApiError(0, `Network error: ${message || 'Unknown network error'}`, 'network')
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

// Short-lived GET cache with in-flight deduplication. Several components mount
// hooks that request the same endpoint at the same time; sharing the promise
// prevents duplicate requests without keeping data stale for long.
const GET_CACHE_TTL_MS = 5000
const getCache = new Map<string, { expiresAt: number; promise: Promise<unknown> }>()

function cacheKey(path: string, params?: QueryParams): string {
  if (!params) return path
  const query = Object.entries(params)
    .filter(([, value]) => value !== null && value !== undefined)
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(String(value))}`)
    .join('&')
  return query ? `${path}?${query}` : path
}

export function invalidateCache(pathPrefix?: string): void {
  if (!pathPrefix) {
    getCache.clear()
    return
  }
  for (const key of [...getCache.keys()]) {
    if (key.startsWith(pathPrefix)) getCache.delete(key)
  }
}

/**
 * The only browser REST client for the Spring Boot API. It reads the Supabase
 * session (never a service-role key) and sends it as a bearer token.
 */
export function get<T>(path: string, params?: QueryParams): Promise<T> {
  const key = cacheKey(path, params)
  const now = Date.now()
  const cached = getCache.get(key)
  if (cached && cached.expiresAt > now) return cached.promise as Promise<T>

  const promise = request<T>('GET', path, { params }).catch(err => {
    getCache.delete(key)
    throw err
  })
  getCache.set(key, { expiresAt: now + GET_CACHE_TTL_MS, promise })
  return promise
}

function invalidateForMutation(path: string): void {
  const segments = path.split('?')[0].split('/').filter(Boolean)
  const apiIndex = segments.indexOf('api')
  const resource = apiIndex >= 0 && segments[apiIndex + 1]
    ? `/api/${segments[apiIndex + 1]}`
    : null

  // Non-API or unrecognised paths keep the conservative full clear.
  if (!resource) {
    invalidateCache()
    return
  }

  const prefixes = new Set<string>([resource])
  // Harvest/batch mutations also affect hive summaries, weights, and goals.
  if (resource === '/api/harvest-sessions' || resource === '/api/batches' || resource === '/api/harvests') {
    prefixes.add('/api/hives')
  }
  prefixes.forEach(prefix => invalidateCache(prefix))
}

/** Authorized create/action calls. Secrets are never sent by browser code. */
export function post<T>(path: string, body: unknown): Promise<T> {
  return request<T>('POST', path, { body }).then(result => {
    invalidateForMutation(path)
    return result
  })
}

/** Authorized profile updates only; callers must not send role/id/email. */
export function put<T>(path: string, body: unknown): Promise<T> {
  return request<T>('PUT', path, { body }).then(result => {
    invalidateForMutation(path)
    return result
  })
}

export function del<T>(path: string): Promise<T> {
  return request<T>('DELETE', path).then(result => {
    invalidateForMutation(path)
    return result
  })
}

export function errorMessage(err: unknown): string {
  if (err instanceof Error && err.message) return err.message
  return 'Unable to load data. Please try again.'
}


