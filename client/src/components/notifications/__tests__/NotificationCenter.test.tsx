import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { NotificationCenter } from '../NotificationCenter'
import { useNotifications } from '@/hooks/useNotifications'
import { READ_NOTIFICATIONS_KEY } from '@/lib/notifications'
import type { NotificationItemDto } from '@/types/api'

vi.mock('@/hooks/useNotifications', () => ({
  useNotifications: vi.fn(),
}))

const notifications: NotificationItemDto[] = [
  {
    id: 'hive-status:hive-1:critical',
    type: 'hive_status',
    severity: 'critical',
    title: 'HIVE-001 needs attention',
    message: 'Hive status is critical.',
    action_url: '/hives/hive-1',
    created_at: new Date(Date.now() - 5 * 60_000).toISOString(),
  },
  {
    id: 'harvest-goal:8',
    type: 'harvest_goal',
    severity: 'success',
    title: 'HIVE-001 harvest goal reached',
    message: 'Estimated honey accumulation reached 100% of the 10 kg target.',
    action_url: '/hives/hive-1',
    created_at: new Date(Date.now() - 60_000).toISOString(),
  },
]

function mockNotifications(overrides: Partial<ReturnType<typeof useNotifications>> = {}) {
  vi.mocked(useNotifications).mockReturnValue({
    data: notifications,
    loading: false,
    error: null,
    reload: vi.fn(),
    ...overrides,
  })
}

function LocationProbe() {
  const location = useLocation()
  return <div data-testid="location">{location.pathname}</div>
}

function renderCenter() {
  return render(
    <MemoryRouter initialEntries={['/']}>
      <Routes>
        <Route path="*" element={<><NotificationCenter /><LocationProbe /></>} />
      </Routes>
    </MemoryRouter>,
  )
}

describe('NotificationCenter', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
  })

  it('shows unread count, opens the popover, and marks all as read', async () => {
    mockNotifications()
    const user = userEvent.setup()
    renderCenter()

    const trigger = screen.getByRole('button', { name: 'Notifications, 2 unread' })
    await user.click(trigger)

    expect(await screen.findByText('HIVE-001 needs attention')).toBeInTheDocument()
    expect(screen.getByText('Hive status is critical.')).toBeInTheDocument()
    expect(screen.getByText('2 unread')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /mark all read/i }))

    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Notifications' })).toBeInTheDocument()
    })
    expect(screen.getByText('All caught up')).toBeInTheDocument()
    const stored = JSON.parse(localStorage.getItem(READ_NOTIFICATIONS_KEY) ?? '[]')
    expect(stored).toEqual(expect.arrayContaining(['hive-status:hive-1:critical', 'harvest-goal:8']))
  })

  it('marks a notification read and navigates to its internal destination', async () => {
    mockNotifications()
    const user = userEvent.setup()
    renderCenter()

    await user.click(screen.getByRole('button', { name: 'Notifications, 2 unread' }))
    await user.click(await screen.findByText('HIVE-001 harvest goal reached'))

    await waitFor(() => {
      expect(screen.getByTestId('location')).toHaveTextContent('/hives/hive-1')
    })
    expect(screen.getByRole('button', { name: 'Notifications, 1 unread' })).toBeInTheDocument()
    expect(screen.queryByText('HIVE-001 harvest goal reached')).not.toBeInTheDocument()
  })

  it('shows an error state with retry and never fabricates alerts', async () => {
    const reload = vi.fn()
    mockNotifications({ data: [], error: 'Unable to reach the server.', reload })
    const user = userEvent.setup()
    renderCenter()

    expect(screen.getByRole('button', { name: 'Notifications' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Notifications' }))

    expect(await screen.findByText('Unable to load notifications.')).toBeInTheDocument()
    expect(screen.queryByRole('listitem')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Try again' }))
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('shows the empty state when the feed has no items and refreshes on demand', async () => {
    const reload = vi.fn()
    mockNotifications({ data: [], error: null, reload })
    const user = userEvent.setup()
    renderCenter()

    await user.click(screen.getByRole('button', { name: 'Notifications' }))
    expect(await screen.findByText('No notifications')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Refresh notifications' }))
    expect(reload).toHaveBeenCalledTimes(1)
  })
})
