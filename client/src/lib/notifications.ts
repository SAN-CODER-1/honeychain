/**
 * Client-side read state for the dashboard notification feed.
 * Notifications themselves are derived by the backend from authoritative records;
 * only the per-browser "read" markers live in localStorage.
 */
export const READ_NOTIFICATIONS_KEY = 'honeychain:notifications:read'
const MAX_READ_IDS = 200

type ReadStorage = Pick<Storage, 'getItem' | 'setItem'>

function resolveStorage(storage?: ReadStorage): ReadStorage | null {
  if (storage) return storage
  try {
    return typeof window !== 'undefined' ? window.localStorage : null
  } catch {
    return null
  }
}

export function loadReadNotificationIds(storage?: ReadStorage): Set<string> {
  const target = resolveStorage(storage)
  if (!target) return new Set()
  try {
    const raw = target.getItem(READ_NOTIFICATIONS_KEY)
    if (!raw) return new Set()
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return new Set()
    return new Set(parsed.filter((value): value is string => typeof value === 'string'))
  } catch {
    return new Set()
  }
}

export function saveReadNotificationIds(ids: Iterable<string>, storage?: ReadStorage): void {
  const target = resolveStorage(storage)
  if (!target) return
  const unique = Array.from(new Set(ids))
  try {
    target.setItem(READ_NOTIFICATIONS_KEY, JSON.stringify(unique.slice(-MAX_READ_IDS)))
  } catch {
    // Storage can be unavailable (private mode/quota); read state is then session-only.
  }
}

export function markNotificationRead(readIds: ReadonlySet<string>, id: string): Set<string> {
  const next = new Set(readIds)
  next.delete(id)
  next.add(id)
  return next
}

export function markAllNotificationsRead(
  notificationIds: Iterable<string>,
  readIds: ReadonlySet<string>,
): Set<string> {
  const next = new Set(readIds)
  for (const id of notificationIds) {
    next.delete(id)
    next.add(id)
  }
  return next
}

export function countUnread(
  notifications: ReadonlyArray<{ id: string }>,
  readIds: ReadonlySet<string>,
): number {
  let count = 0
  for (const notification of notifications) {
    if (!readIds.has(notification.id)) count += 1
  }
  return count
}

/**
 * Only internal dashboard routes are valid notification destinations.
 * Rejects protocol-relative or absolute URLs so the feed cannot redirect off-site.
 */
export function safeNotificationUrl(url: string | null | undefined): string | null {
  if (!url) return null
  const trimmed = url.trim()
  if (!trimmed.startsWith('/') || trimmed.startsWith('//')) return null
  if (trimmed.includes('\\')) return null
  return trimmed
}
