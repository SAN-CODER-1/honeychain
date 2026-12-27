import { useCallback } from 'react'
import { useQuery } from '@tanstack/react-query'
import * as apiClient from '@/lib/apiClient'
import { queryClient } from '@/lib/queryClient'
import { queryKeys } from '@/lib/queryKeys'
import type {
  ClaimDeviceRequest,
  ClaimDeviceResponse,
  DiscoveredDeviceDto,
  DiscoveredDevicesResponse,
  VerifyDevicePinRequest,
  VerifyDevicePinResponse,
} from '@/types/api'

/**
 * Farmer-facing device discovery only. The API never returns sessions,
 * credential hashes, internal UUIDs, or endpoints to this layer.
 */
const EMPTY_DISCOVERED: DiscoveredDeviceDto[] = []

export function useDiscoveredDevices() {
  const query = useQuery({
    queryKey: queryKeys.discoveredDevices(),
    staleTime: 10_000,
    // A newly bootstrapped sensor should appear without a manual page reload.
    refetchInterval: 10_000,
    queryFn: async () => {
      const response = await apiClient.get<DiscoveredDevicesResponse>(
        '/api/device-provisioning/discovered',
      )
      return response.devices ?? []
    },
  })

  const reload = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.discoveredDevices() })
  }, [])

  return {
    data: query.data ?? EMPTY_DISCOVERED,
    loading: query.isPending,
    error: query.error ? apiClient.errorMessage(query.error) : null,
    reload,
  }
}

export function verifyDevicePin(request: VerifyDevicePinRequest): Promise<VerifyDevicePinResponse> {
  return apiClient.post<VerifyDevicePinResponse>('/api/device-provisioning/verify-pin', request)
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.discoveredDevices() })
      return result
    })
}

export function claimDevice(request: ClaimDeviceRequest): Promise<ClaimDeviceResponse> {
  return apiClient.post<ClaimDeviceResponse>('/api/device-provisioning/claim', request)
    .then(result => {
      void queryClient.invalidateQueries({ queryKey: queryKeys.discoveredDevices() })
      void queryClient.invalidateQueries({ queryKey: queryKeys.hives() })
      void queryClient.invalidateQueries({ queryKey: queryKeys.notifications() })
      return result
    })
}
