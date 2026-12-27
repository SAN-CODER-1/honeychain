import React, { useCallback, useMemo, useState } from 'react'
import * as Popover from '@radix-ui/react-popover'
import { useNavigate } from 'react-router-dom'
import {
  AlertCircle, AlertTriangle, Bell, CheckCheck, CheckCircle2, Info, RefreshCw,
} from 'lucide-react'
import { useNotifications } from '@/hooks/useNotifications'
import {
  countUnread, loadReadNotificationIds, markAllNotificationsRead,
  markNotificationRead, safeNotificationUrl, saveReadNotificationIds,
} from '@/lib/notifications'
import { cn, timeAgo } from '@/lib/utils'
import type { NotificationItemDto } from '@/types/api'

const severityStyles: Record<string, { badge: string; icon: string; Icon: typeof Info }> = {
  critical: {
    badge: 'border-red-200 bg-red-50 text-red-700',
    icon: 'text-red-600',
    Icon: AlertCircle,
  },
  warning: {
    badge: 'border-amber-200 bg-amber-50 text-amber-700',
    icon: 'text-amber-600',
    Icon: AlertTriangle,
  },
  success: {
    badge: 'border-sage-200 bg-sage-50 text-sage-700',
    icon: 'text-sage-600',
    Icon: CheckCircle2,
  },
  info: {
    badge: 'border-sky-200 bg-sky-50 text-sky-700',
    icon: 'text-sky-600',
    Icon: Info,
  },
}

function severityStyle(severity: string) {
  return severityStyles[severity?.toLowerCase()] ?? severityStyles.info
}

interface NotificationRowProps {
  item: NotificationItemDto
  unread: boolean
  onSelect: (item: NotificationItemDto) => void
}

function NotificationRow({ item, unread, onSelect }: NotificationRowProps) {
  const { badge, icon, Icon } = severityStyle(item.severity)
  return (
    <li>
      <button
        type="button"
        onClick={() => onSelect(item)}
        className={cn(
          'flex w-full items-start gap-3 px-4 py-3 text-left transition-colors hover:bg-honey-50 focus:outline-none focus-visible:bg-honey-50',
          unread && 'bg-honey-50/40',
        )}
      >
        <span className={cn('mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-xl border', badge)}>
          <Icon size={15} className={icon} aria-hidden="true" />
        </span>
        <span className="min-w-0 flex-1">
          <span className="flex items-start justify-between gap-2">
            <span className={cn('text-sm text-gray-900', unread ? 'font-semibold' : 'font-medium')}>
              {item.title}
            </span>
            {unread && (
              <span
                className="mt-1.5 h-2 w-2 shrink-0 rounded-full bg-honey-500"
                aria-label="Unread"
              />
            )}
          </span>
          <span className="mt-0.5 block text-xs leading-relaxed text-gray-500">{item.message}</span>
          <span className="mt-1 block text-[11px] text-gray-400">{timeAgo(item.created_at)}</span>
        </span>
      </button>
    </li>
  )
}

/**
 * Header bell fed by GET /api/notifications. Unread state is tracked per
 * browser in localStorage; opening or clicking an item marks it read.
 */
export function NotificationCenter() {
  const navigate = useNavigate()
  const { data: notifications, loading, error, reload } = useNotifications()
  const [open, setOpen] = useState(false)
  const [readIds, setReadIds] = useState<Set<string>>(() => loadReadNotificationIds())

  const unreadCount = useMemo(() => countUnread(notifications, readIds), [notifications, readIds])

  const updateReadIds = useCallback((next: Set<string>) => {
    setReadIds(next)
    saveReadNotificationIds(next)
  }, [])

  const handleSelect = useCallback((item: NotificationItemDto) => {
    updateReadIds(markNotificationRead(readIds, item.id))
    const destination = safeNotificationUrl(item.action_url)
    setOpen(false)
    if (destination) navigate(destination)
  }, [navigate, readIds, updateReadIds])

  const handleMarkAllRead = useCallback(() => {
    updateReadIds(markAllNotificationsRead(notifications.map(item => item.id), readIds))
  }, [notifications, readIds, updateReadIds])

  const triggerLabel = unreadCount > 0
    ? `Notifications, ${unreadCount} unread`
    : 'Notifications'

  return (
    <Popover.Root open={open} onOpenChange={setOpen}>
      <Popover.Trigger asChild>
        <button
          type="button"
          aria-label={triggerLabel}
          className="relative rounded-xl p-2 text-gray-500 transition-colors hover:bg-gray-100 focus:outline-none focus:ring-2 focus:ring-honey-400 data-[state=open]:bg-gray-100"
        >
          <Bell size={18} aria-hidden="true" />
          {unreadCount > 0 && (
            <span
              className="absolute -right-0.5 -top-0.5 flex h-4 min-w-[1rem] items-center justify-center rounded-full bg-red-500 px-1 text-[10px] font-bold leading-none text-white"
              aria-hidden="true"
            >
              {unreadCount > 9 ? '9+' : unreadCount}
            </span>
          )}
        </button>
      </Popover.Trigger>

      <Popover.Portal>
        <Popover.Content
          align="end"
          sideOffset={8}
          collisionPadding={12}
          aria-label="Notifications"
          className="notification-panel z-50 w-[22rem] max-w-[calc(100vw-2rem)] overflow-hidden rounded-2xl border border-gray-100 bg-white shadow-card-hover focus:outline-none"
        >
          <div className="flex items-center justify-between gap-3 border-b border-gray-100 px-4 py-3">
            <div>
              <p className="text-sm font-semibold text-gray-900">Notifications</p>
              <p className="text-[11px] text-gray-400">
                {unreadCount > 0 ? `${unreadCount} unread` : 'All caught up'}
              </p>
            </div>
            <div className="flex items-center gap-1">
              <button
                type="button"
                onClick={handleMarkAllRead}
                disabled={unreadCount === 0}
                className="inline-flex items-center gap-1 rounded-lg px-2 py-1 text-[11px] font-medium text-honey-700 transition-colors hover:bg-honey-50 focus:outline-none focus:ring-2 focus:ring-honey-400 disabled:cursor-not-allowed disabled:opacity-40"
              >
                <CheckCheck size={13} aria-hidden="true" /> Mark all read
              </button>
              <button
                type="button"
                onClick={reload}
                aria-label="Refresh notifications"
                className="rounded-lg p-1.5 text-gray-400 transition-colors hover:bg-gray-100 hover:text-gray-600 focus:outline-none focus:ring-2 focus:ring-honey-400"
              >
                <RefreshCw size={13} className={loading ? 'animate-spin' : undefined} aria-hidden="true" />
              </button>
            </div>
          </div>

          {error && notifications.length === 0 ? (
            <div role="alert" className="px-4 py-6 text-center">
              <p className="text-sm text-red-700">Unable to load notifications.</p>
              <p className="mt-1 text-xs text-gray-500">{error}</p>
              <button
                type="button"
                onClick={reload}
                className="mt-3 rounded-lg border border-gray-200 px-3 py-1.5 text-xs font-medium text-gray-700 hover:bg-gray-50 focus:outline-none focus:ring-2 focus:ring-honey-400"
              >
                Try again
              </button>
            </div>
          ) : loading && notifications.length === 0 ? (
            <p role="status" className="px-4 py-6 text-center text-sm text-gray-500">
              Loading notifications…
            </p>
          ) : notifications.length === 0 ? (
            <div className="px-4 py-8 text-center">
              <Bell size={22} className="mx-auto text-gray-300" aria-hidden="true" />
              <p className="mt-2 text-sm font-medium text-gray-600">No notifications</p>
              <p className="mt-1 text-xs text-gray-400">
                Hive health, sensor connectivity, batch proof, and harvest goal alerts will appear here.
              </p>
            </div>
          ) : (
            <>
              {error && (
                <p role="alert" className="border-b border-amber-100 bg-amber-50 px-4 py-2 text-[11px] text-amber-800">
                  Showing the last loaded notifications. {error}
                </p>
              )}
              <ul className="max-h-96 divide-y divide-gray-50 overflow-y-auto">
                {notifications.map(item => (
                  <NotificationRow
                    key={item.id}
                    item={item}
                    unread={!readIds.has(item.id)}
                    onSelect={handleSelect}
                  />
                ))}
              </ul>
            </>
          )}

          <Popover.Arrow className="fill-white" width={12} height={6} />
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  )
}
