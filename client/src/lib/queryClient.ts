import { QueryClient } from '@tanstack/react-query'
import { ApiError } from '@/lib/apiClient'

/**
 * Shared server-state cache. Data is considered fresh briefly to avoid
 * duplicate requests on navigation, then revalidated in the background.
 */
export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // Always run the query function so the shared apiClient can surface its
      // typed offline error message instead of TanStack pausing indefinitely.
      networkMode: 'always',
      staleTime: 15_000,
      gcTime: 5 * 60_000,
      refetchOnWindowFocus: false,
      refetchOnReconnect: true,
      retry: (failureCount, error) => {
        if (error instanceof ApiError) {
          if (error.kind === 'offline' || error.kind === 'auth' || error.kind === 'timeout') return false
          if (error.status >= 400 && error.status < 500) return false
        }
        return failureCount < 2
      },
      retryDelay: attempt => Math.min(1000 * 2 ** attempt, 8000),
    },
    mutations: {
      // Writes are never queued offline: fail fast with the apiClient offline error.
      networkMode: 'always',
      retry: false,
    },
  },
})
