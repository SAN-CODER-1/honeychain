import React, { useState } from 'react'
import { LockKeyhole, Mail, ShieldCheck, UserRound } from 'lucide-react'
import {
  Badge, Button, Card, CardHeader, CardTitle, EmptyState, ErrorBanner,
  Input, PageHeader, Skeleton,
} from '@/components/ui'
import { useToast } from '@/components/notifications/toast-context'
import { errorMessage } from '@/lib/apiClient'
import { formatDateTime } from '@/lib/utils'
import { updateProfile, useProfile } from '@/hooks/useProfile'
import type { ProfileUpdate, UserProfile } from '@/types/profile'

function ProfileForm({ initialProfile }: { initialProfile: UserProfile }) {
  const toast = useToast()
  const [profile, setProfile] = useState(initialProfile)
  const [form, setForm] = useState(() => ({
    full_name: initialProfile.full_name ?? '',
    phone: initialProfile.phone ?? '',
    avatar_url: initialProfile.avatar_url ?? '',
  }))
  const [saving, setSaving] = useState(false)
  const [fieldError, setFieldError] = useState<string | null>(null)
  const [saveError, setSaveError] = useState<string | null>(null)
  const [saved, setSaved] = useState(false)

  async function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSaving(true)
    setSaved(false)
    setFieldError(null)
    setSaveError(null)

    const avatarUrl = form.avatar_url.trim()
    if (avatarUrl) {
      try {
        const parsed = new URL(avatarUrl)
        if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') throw new Error('invalid protocol')
      } catch {
        setFieldError('Avatar URL must be a valid http(s) URL.')
        setSaving(false)
        return
      }
    }

    // Role, id and email are deliberately excluded from the request body.
    const payload: ProfileUpdate = {
      full_name: form.full_name.trim(),
      phone: form.phone.trim(),
      avatar_url: avatarUrl,
    }

    try {
      const updated = await updateProfile(payload)
      setProfile(updated)
      setForm({
        full_name: updated.full_name ?? '',
        phone: updated.phone ?? '',
        avatar_url: updated.avatar_url ?? '',
      })
      setSaved(true)
      toast.success('Profile saved', 'Your contact details were updated.')
    } catch (err) {
      const message = errorMessage(err)
      setSaveError(message)
      toast.error('Unable to save profile', message)
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="User Profile"
        description="Update your beekeeper contact details. Authentication is managed by Supabase Auth."
      />

      {saveError && <ErrorBanner message={saveError} />}
      {fieldError && <ErrorBanner message={fieldError} />}
      {saved && (
        <div role="status" className="rounded-xl border border-sage-200 bg-sage-50 px-4 py-3 text-sm text-sage-700">
          Profile saved successfully.
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <Card className="lg:col-span-2">
          <CardHeader>
            <CardTitle>Editable details</CardTitle>
            <UserRound size={18} className="text-honey-500" />
          </CardHeader>
          <form className="space-y-5" onSubmit={handleSubmit}>
            <div>
              <label htmlFor="full_name" className="block text-sm font-medium text-gray-700 mb-1.5">Full name</label>
              <Input
                id="full_name"
                value={form.full_name}
                onChange={event => setForm(previous => ({ ...previous, full_name: event.target.value }))}
                placeholder="Your name"
                autoComplete="name"
                maxLength={120}
              />
            </div>
            <div>
              <label htmlFor="phone" className="block text-sm font-medium text-gray-700 mb-1.5">Phone</label>
              <Input
                id="phone"
                value={form.phone}
                onChange={event => setForm(previous => ({ ...previous, phone: event.target.value }))}
                placeholder="Contact number"
                autoComplete="tel"
                maxLength={40}
              />
            </div>
            <div>
              <label htmlFor="avatar_url" className="block text-sm font-medium text-gray-700 mb-1.5">Avatar URL</label>
              <Input
                id="avatar_url"
                type="url"
                value={form.avatar_url}
                onChange={event => setForm(previous => ({ ...previous, avatar_url: event.target.value }))}
                placeholder="https://example.com/avatar.png"
                maxLength={500}
              />
              <p className="mt-1 text-xs text-gray-400">Optional http(s) image URL. Leave blank to clear.</p>
            </div>
            <div className="flex items-center gap-3 pt-1">
              <Button type="submit" disabled={saving}>
                {saving ? 'Saving…' : 'Save profile'}
              </Button>
              {saving && <span className="text-sm text-gray-400">Sending update…</span>}
            </div>
          </form>
        </Card>

        <div className="space-y-6">
          <Card>
            <CardHeader>
              <CardTitle>Account</CardTitle>
              <LockKeyhole size={18} className="text-gray-400" />
            </CardHeader>
            <div className="space-y-4 text-sm">
              <div className="rounded-xl bg-gray-50 p-3">
                <div className="flex items-center gap-2 text-xs text-gray-400"><Mail size={14} />Email</div>
                <p className="mt-1 font-medium text-gray-800 break-all">{profile.email}</p>
                <p className="mt-1 text-xs text-gray-400">Read-only · managed by Supabase Auth</p>
              </div>
              <div className="rounded-xl bg-gray-50 p-3">
                <div className="flex items-center gap-2 text-xs text-gray-400"><ShieldCheck size={14} />Role</div>
                <div className="mt-2"><Badge className="capitalize">{profile.role || 'unassigned'}</Badge></div>
                <p className="mt-1 text-xs text-gray-400">Read-only · assigned by an administrator</p>
              </div>
              <div className="rounded-xl bg-gray-50 p-3">
                <div className="text-xs text-gray-400">Last updated</div>
                <p className="mt-1 font-medium text-gray-800">{formatDateTime(profile.updated_at)}</p>
              </div>
            </div>
          </Card>

          {profile.avatar_url && (
            <Card className="text-center">
              <img
                src={profile.avatar_url}
                alt="Current profile avatar"
                className="mx-auto h-20 w-20 rounded-full object-cover border border-gray-200"
              />
              <p className="mt-2 text-xs text-gray-400">Current avatar</p>
            </Card>
          )}
        </div>
      </div>
    </div>
  )
}

export default function ProfilePage() {
  const { data, loading, error } = useProfile()

  if (loading) {
    return (
      <div className="space-y-6">
        <Skeleton className="h-20" />
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
          <Skeleton className="h-96 lg:col-span-2" />
          <Skeleton className="h-72" />
        </div>
      </div>
    )
  }

  if (error || !data) {
    return (
      <div className="space-y-4">
        {error && <ErrorBanner message={error} />}
        <Card><EmptyState title="Profile unavailable" description="Your profile could not be loaded. Please try again." /></Card>
      </div>
    )
  }

  return <ProfileForm initialProfile={data} />
}
