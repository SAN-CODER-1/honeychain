import { useEffect, useState } from 'react'
import { WifiOff } from 'lucide-react'

export function OfflineBanner() {
  const [online, setOnline] = useState(() =>
    typeof navigator === 'undefined' ? true : navigator.onLine)

  useEffect(() => {
    const handleOnline = () => setOnline(true)
    const handleOffline = () => setOnline(false)
    window.addEventListener('online', handleOnline)
    window.addEventListener('offline', handleOffline)
    return () => {
      window.removeEventListener('online', handleOnline)
      window.removeEventListener('offline', handleOffline)
    }
  }, [])

  if (online) return null

  return (
    <div
      role="status"
      aria-live="polite"
      className="fixed inset-x-0 top-0 z-[100] flex flex-wrap items-center justify-center gap-3 bg-amber-600 px-4 py-2 text-sm font-medium text-white shadow-md"
    >
      <WifiOff size={16} aria-hidden="true" />
      <span>No internet connection. Showing last loaded data where available; actions are unavailable until you reconnect.</span>
      <button
        type="button"
        onClick={() => window.location.reload()}
        className="rounded-md border border-white/40 bg-white/10 px-2.5 py-1 text-xs font-semibold hover:bg-white/20 focus:outline-none focus:ring-2 focus:ring-white"
      >
        Retry
      </button>
    </div>
  )
}
