import { useCallback, useEffect, useRef, useState } from 'react'
import * as apiClient from '@/lib/apiClient'
import type {
  ClaimDeviceRequest,
  ClaimDeviceResponse,
  DiscoveredDeviceDto,
  DiscoveredDevicesResponse,
} from '@/types/api'

/**
 * Farmer-facing device discovery only. The API never returns sessions,
 * credential hashes, internal UUIDs, or endpoints to this layer.
 */
export function useDiscoveredDevices() {
  const [data, setData] = useState<DiscoveredDeviceDto[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [reloadKey, setReloadKey] = useState(0)
  const loadedOnce = useRef(false)

  const reload = useCallback(() => setReloadKey(key => key + 1), [])

  // A newly bootstrapped sensor should appear without a manual page reload.
  useEffect(() => {
    const timer = window.setInterval(() => setReloadKey(key => key + 1), 10000)
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => {
    let cancelled = false
    // Keep existing cards visible during background refresh; only the first
    // load shows the skeleton.
    if (!loadedOnce.current) setLoading(true)
    setError(null)

    apiClient.get<DiscoveredDevicesResponse>('/api/device-provisioning/discovered')
      .then(response => { if (!cancelled) setData(response.devices ?? []) })
      .catch(err => { if (!cancelled) setError(apiClient.errorMessage(err)) })
      .finally(() => {
        if (!cancelled) {
          loadedOnce.current = true
          setLoading(false)
        }
      })

    return () => { cancelled = true }
  }, [reloadKey])

  return { data, loading, error, reload }
}

export function claimDevice(request: ClaimDeviceRequest): Promise<ClaimDeviceResponse> {
  return apiClient.post<ClaimDeviceResponse>('/api/device-provisioning/claim', request)
}
