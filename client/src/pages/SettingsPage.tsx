import React from 'react'
import { Link } from 'react-router-dom'
import { Settings, UserRound, MapPin, ShieldCheck, Hexagon, ChevronRight } from 'lucide-react'
import { useApiaries, useHives } from '@/hooks/useData'
import { useProfile } from '@/hooks/useProfile'
import {
  Badge, Card, CardHeader, CardTitle, ErrorBanner, PageHeader, Skeleton,
} from '@/components/ui'
import { formatDateTime } from '@/lib/utils'

export default function SettingsPage() {
  const { data: profile, loading: profileLoading, error: profileError } = useProfile()
  const { data: apiaries, loading: apiariesLoading, error: apiariesError } = useApiaries()
  const { data: hives, loading: hivesLoading, error: hivesError } = useHives()

  const loading = profileLoading || apiariesLoading || hivesLoading
  const error = profileError ?? apiariesError ?? hivesError

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} />}
      <PageHeader
        title="Settings"
        description="Account, apiary, and workspace overview. Profile details are edited on the profile page."
      />

      {loading ? (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          {[...Array(4)].map((_, index) => <Skeleton key={index} className="h-36" />)}
        </div>
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <Card>
            <CardHeader>
              <CardTitle>Account</CardTitle>
              <UserRound size={18} className="text-honey-500" />
            </CardHeader>
            <div className="space-y-3 text-sm">
              <div className="rounded-xl bg-gray-50 p-3">
                <div className="text-xs text-gray-400">Name</div>
                <p className="mt-1 font-medium text-gray-800">{profile?.full_name || 'Not set'}</p>
              </div>
              <div className="rounded-xl bg-gray-50 p-3">
                <div className="text-xs text-gray-400">Email</div>
                <p className="mt-1 break-all font-medium text-gray-800">{profile?.email ?? '—'}</p>
              </div>
              <div className="rounded-xl bg-gray-50 p-3">
                <div className="flex items-center gap-1 text-xs text-gray-400"><ShieldCheck size={13} />Role</div>
                <div className="mt-2"><Badge className="capitalize">{profile?.role || 'unassigned'}</Badge></div>
              </div>
            </div>
            <Link
              to="/profile"
              className="mt-4 inline-flex items-center gap-1 text-sm font-medium text-honey-700 hover:text-honey-800"
            >
              Edit profile <ChevronRight size={14} />
            </Link>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Apiaries</CardTitle>
              <MapPin size={18} className="text-honey-500" />
            </CardHeader>
            {apiaries.length === 0 ? (
              <p className="text-sm text-gray-400">No apiaries are assigned to this account.</p>
            ) : (
              <div className="space-y-2">
                {apiaries.map(apiary => {
                  const hiveCount = hives.filter(hive => hive.apiary_id === apiary.id).length
                  return (
                    <div key={apiary.id} className="flex items-center justify-between gap-3 rounded-xl bg-gray-50 px-3 py-2 text-sm">
                      <div className="min-w-0">
                        <div className="truncate font-medium text-gray-800">{apiary.name}</div>
                        <div className="truncate text-xs text-gray-400">{apiary.location || 'No location recorded'}</div>
                      </div>
                      <span className="shrink-0 rounded-full bg-honey-100 px-2 py-0.5 text-xs font-medium text-honey-700">
                        {hiveCount} {hiveCount === 1 ? 'hive' : 'hives'}
                      </span>
                    </div>
                  )
                })}
              </div>
            )}
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Workspace</CardTitle>
              <Hexagon size={18} className="text-honey-500" />
            </CardHeader>
            <dl className="space-y-2 text-sm">
              <div className="flex items-center justify-between rounded-xl bg-gray-50 px-3 py-2">
                <dt className="text-gray-600">Apiaries</dt>
                <dd className="font-semibold text-gray-800">{apiaries.length}</dd>
              </div>
              <div className="flex items-center justify-between rounded-xl bg-gray-50 px-3 py-2">
                <dt className="text-gray-600">Hives</dt>
                <dd className="font-semibold text-gray-800">{hives.length}</dd>
              </div>
              <div className="flex items-center justify-between rounded-xl bg-gray-50 px-3 py-2">
                <dt className="text-gray-600">Profile last updated</dt>
                <dd className="font-semibold text-gray-800">{profile?.updated_at ? formatDateTime(profile.updated_at) : '—'}</dd>
              </div>
            </dl>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Platform configuration</CardTitle>
              <Settings size={18} className="text-gray-400" />
            </CardHeader>
            <div className="space-y-3 text-sm text-gray-600">
              <p>The workspace uses Supabase Auth for sign-in and the Honey Chain Spring Boot API for all data operations.</p>
              <p>AI observations are advisory only, and blockchain anchoring is shown only when a real anchoring record exists.</p>
            </div>
          </Card>
        </div>
      )}
    </div>
  )
}
