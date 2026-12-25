import { useCallback } from 'react'
import { useQuery } from '@tanstack/react-query'
import { errorMessage, get, put } from '@/lib/apiClient'
import { queryClient } from '@/lib/queryClient'
import { queryKeys } from '@/lib/queryKeys'
import type { ProfileUpdate, UserProfile } from '@/types/profile'

/** Typed profile API calls. All requests go through the shared REST client. */
export function fetchProfile(): Promise<UserProfile> {
  return get<UserProfile>('/api/me')
}

export function updateProfile(update: ProfileUpdate): Promise<UserProfile> {
  return put<UserProfile>('/api/me', update).then(result => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.profile() })
    return result
  })
}

export function useProfile() {
  const query = useQuery({
    queryKey: queryKeys.profile(),
    staleTime: 60_000,
    queryFn: fetchProfile,
  })

  const refetch = useCallback(async () => {
    const result = await query.refetch()
    if (result.error) throw result.error
    return result.data as UserProfile
  }, [query])

  return {
    data: query.data ?? null,
    loading: query.isPending,
    error: query.error ? errorMessage(query.error) : null,
    refetch,
  }
}
