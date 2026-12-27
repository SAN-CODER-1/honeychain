import { describe, expect, it } from 'vitest'
import {
  READ_NOTIFICATIONS_KEY,
  countUnread,
  loadReadNotificationIds,
  markAllNotificationsRead,
  markNotificationRead,
  safeNotificationUrl,
  saveReadNotificationIds,
} from '../notifications'

function memoryStorage(initial: Record<string, string> = {}) {
  const data = new Map(Object.entries(initial))
  return {
    getItem: (key: string) => data.get(key) ?? null,
    setItem: (key: string, value: string) => { data.set(key, value) },
    dump: () => Object.fromEntries(data),
  }
}

describe('notification read-state helpers', () => {
  it('loads and saves read ids as a bounded unique list', () => {
    const storage = memoryStorage()
    saveReadNotificationIds(['a', 'b', 'a'], storage)
    expect(JSON.parse(storage.dump()[READ_NOTIFICATIONS_KEY])).toEqual(['a', 'b'])

    const loaded = loadReadNotificationIds(storage)
    expect(Array.from(loaded)).toEqual(['a', 'b'])
  })

  it('treats corrupt or missing storage as empty read state', () => {
    expect(loadReadNotificationIds(memoryStorage()).size).toBe(0)
    expect(loadReadNotificationIds(memoryStorage({ [READ_NOTIFICATIONS_KEY]: 'not-json' })).size).toBe(0)
    expect(loadReadNotificationIds(memoryStorage({ [READ_NOTIFICATIONS_KEY]: '{"x":1}' })).size).toBe(0)
  })

  it('counts and marks unread notifications', () => {
    const items = [{ id: 'a' }, { id: 'b' }, { id: 'c' }]
    const read = new Set(['a'])
    expect(countUnread(items, read)).toBe(2)

    const single = markNotificationRead(read, 'b')
    expect(countUnread(items, single)).toBe(1)
    expect(read.has('b')).toBe(false)

    const all = markAllNotificationsRead(items.map(item => item.id), single)
    expect(countUnread(items, all)).toBe(0)
  })

  it('rejects off-site or malformed notification links', () => {
    expect(safeNotificationUrl('/hives/abc')).toBe('/hives/abc')
    expect(safeNotificationUrl(' /batches/1 ')).toBe('/batches/1')
    expect(safeNotificationUrl('https://evil.example/phish')).toBeNull()
    expect(safeNotificationUrl('//evil.example/phish')).toBeNull()
    expect(safeNotificationUrl('/\\evil.example')).toBeNull()
    expect(safeNotificationUrl(null)).toBeNull()
    expect(safeNotificationUrl('')).toBeNull()
  })
})
