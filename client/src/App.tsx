import { lazy, Suspense } from 'react'
import { BrowserRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { Layout } from '@/components/layout/Layout'
import { DEVICE_SIMULATOR_ENABLED } from '@/lib/deviceSimulatorApi'
import { OfflineBanner } from '@/components/common/OfflineBanner'
import { ToastProvider } from '@/components/notifications/ToastProvider'
import { ApiaryProvider } from '@/contexts/ApiaryContext'
import { AuthProvider, useAuth } from '@/contexts/AuthContext'
import { Spinner } from '@/components/ui'
import DashboardPage from '@/pages/DashboardPage'
import HivesPage from '@/pages/HivesPage'
import HiveDetailPage from '@/pages/HiveDetailPage'
import BatchesPage from '@/pages/BatchesPage'
import BatchDetailPage from '@/pages/BatchDetailPage'
import SensorAnalyticsPage from '@/pages/SensorAnalyticsPage'
import CuringAnalyticsPage from '@/pages/CuringAnalyticsPage'
import OpeningHistoryPage from '@/pages/OpeningHistoryPage'
import VerifyBatchPage from '@/pages/VerifyBatchPage'
import SignInPage from '@/pages/SignInPage'
import ProfilePage from '@/pages/ProfilePage'
import HarvestSessionPage from '@/pages/HarvestSessionPage'
import HiveMapPage from '@/pages/HiveMapPage'
import AIInsightsPage from '@/pages/AIInsightsPage'
import BlockchainRecordsPage from '@/pages/BlockchainRecordsPage'
import QrVerificationPage from '@/pages/QrVerificationPage'
import ReportsPage from '@/pages/ReportsPage'
import SettingsPage from '@/pages/SettingsPage'

// Local-development simulator: loaded only when enabled, never linked in production.
const DeviceSimulatorPage = lazy(() => import('@/pages/DeviceSimulatorPage'))

function ProtectedLayout() {
  const { session, loading } = useAuth()
  const location = useLocation()

  if (loading) {
    return (
      <div className="min-h-screen flex flex-col items-center justify-center gap-3 text-gray-500">
        <Spinner size="lg" />
        <span className="text-sm">Restoring session…</span>
      </div>
    )
  }

  if (!session) return <Navigate to="/signin" replace state={{ from: location }} />

  return <Layout />
}

function App() {
  return (
    <BrowserRouter>
      <ToastProvider>
        <OfflineBanner />
        <AuthProvider>
          <ApiaryProvider>
            <Routes>
            <Route path="/signin" element={<SignInPage />} />
            <Route path="verify/:batchCode" element={<VerifyBatchPage />} />
            <Route element={<ProtectedLayout />}>
              <Route index element={<DashboardPage />} />
              <Route path="hives" element={<HivesPage />} />
              <Route path="hives/:hiveId" element={<HiveDetailPage />} />
              <Route path="harvest-sessions/:sessionId" element={<HarvestSessionPage />} />
              <Route path="batches" element={<BatchesPage />} />
              <Route path="batches/:batchId" element={<BatchDetailPage />} />
              <Route path="hive-map" element={<HiveMapPage />} />
              <Route path="analytics/sensors" element={<SensorAnalyticsPage />} />
              <Route path="analytics/curing" element={<CuringAnalyticsPage />} />
              <Route path="openings" element={<OpeningHistoryPage />} />
              <Route path="ai-insights" element={<AIInsightsPage />} />
              <Route path="blockchain" element={<BlockchainRecordsPage />} />
              <Route path="qr" element={<QrVerificationPage />} />
              <Route path="reports" element={<ReportsPage />} />
              <Route path="settings" element={<SettingsPage />} />
              <Route path="profile" element={<ProfilePage />} />
              {DEVICE_SIMULATOR_ENABLED && (
                <Route
                  path="device-simulator"
                  element={
                    <Suspense fallback={<div className="flex justify-center py-16"><Spinner size="lg" /></div>}>
                      <DeviceSimulatorPage />
                    </Suspense>
                  }
                />
              )}
              <Route path="*" element={<Navigate to="/" replace />} />
            </Route>
            </Routes>
          </ApiaryProvider>
        </AuthProvider>
      </ToastProvider>
    </BrowserRouter>
  )
}

export default App
