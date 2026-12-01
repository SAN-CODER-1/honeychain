import { useCallback, useEffect, useState } from 'react'
import { errorMessage, get, put } from '@/lib/apiClient'
import type { ProfileUpdate, UserProfile } from '@/types/profile'

/** Typed profile API calls. All requests go through the shared REST client. */
export function fetchProfile(): Promise<UserProfile> {
  return get<UserProfile>('/api/me')
}

export function updateProfile(update: ProfileUpdate): Promise<UserProfile> {
  return put<UserProfile>('/api/me', update)
}

export function useProfile() {
  const [data, setData] = useState<UserProfile | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false

    fetchProfile()
      .then(profile => { if (!cancelled) setData(profile) })
      .catch(err => { if (!cancelled) setError(errorMessage(err)) })
      .finally(() => { if (!cancelled) setLoading(false) })

    return () => { cancelled = true }
  }, [])

  const refetch = useCallback(async () => {
    const profile = await fetchProfile()
    setData(profile)
    return profile
  }, [])

  return { data, loading, error, refetch }
}
