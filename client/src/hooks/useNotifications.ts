import { useQuery } from '@tanstack/react-query'
import * as apiClient from '@/lib/apiClient'
import { queryKeys } from '@/lib/queryKeys'
import type { NotificationItemDto, NotificationsResponse } from '@/types/api'

const EMPTY_NOTIFICATIONS: NotificationItemDto[] = []

/**
 * Ownership-scoped notification feed built by the backend from real hives,
 * devices, batches, and persisted harvest-goal events. Nothing is fabricated
 * client-side; polling keeps the bell fresh without a websocket dependency.
 */
export function useNotifications() {
  const query = useQuery({
    queryKey: queryKeys.notifications(),
    staleTime: 15_000,
    refetchInterval: 30_000,
    refetchOnWindowFocus: true,
    queryFn: async () => {
      const response = await apiClient.get<NotificationsResponse>('/api/notifications')
      return response.notifications ?? []
    },
  })

  return {
    data: query.data ?? EMPTY_NOTIFICATIONS,
    loading: query.isPending,
    error: query.error ? apiClient.errorMessage(query.error) : null,
    reload: () => {
      void query.refetch()
    },
  }
}
