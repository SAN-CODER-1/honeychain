import React, { useState } from 'react'
import { Navigate, useLocation, useNavigate } from 'react-router-dom'
import { AlertCircle, LogIn } from 'lucide-react'
import { useAuth } from '@/contexts/AuthContext'
import { Button, Card, Input } from '@/components/ui'

interface RedirectState {
  from?: { pathname?: string; search?: string }
}

export default function SignInPage() {
  const { session, loading, error: authError, signIn } = useAuth()
  const location = useLocation()
  const navigate = useNavigate()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [submitting, setSubmitting] = useState(false)

  const state = location.state as RedirectState | null
  const destination = `${state?.from?.pathname ?? '/'}${state?.from?.search ?? ''}`

  if (session) return <Navigate to={destination} replace />

  const handleSubmit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setSubmitting(true)
    try {
      await signIn(email, password)
      navigate(destination, { replace: true })
    } catch {
      // The error is exposed by AuthContext and rendered below.
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="min-h-screen flex items-center justify-center bg-gray-50 bg-honey-pattern px-4">
      <Card className="w-full max-w-md space-y-6">
        <div className="text-center">
          <div className="w-12 h-12 bg-honey-gradient rounded-2xl flex items-center justify-center mx-auto mb-4 shadow-honey text-2xl" aria-hidden="true">🍯</div>
          <h1 className="font-display font-bold text-2xl text-gray-900">Sign in to HoneyChain</h1>
          <p className="text-sm text-gray-500 mt-1">Use your Supabase account to view your hives.</p>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4" noValidate={false}>
          <div>
            <label htmlFor="signin-email" className="block text-sm font-medium text-gray-700 mb-1">Email</label>
            <Input
              id="signin-email"
              name="email"
              type="email"
              autoComplete="email"
              required
              value={email}
              onChange={e => setEmail(e.target.value)}
              placeholder="you@example.com"
            />
          </div>
          <div>
            <label htmlFor="signin-password" className="block text-sm font-medium text-gray-700 mb-1">Password</label>
            <Input
              id="signin-password"
              name="password"
              type="password"
              autoComplete="current-password"
              required
              value={password}
              onChange={e => setPassword(e.target.value)}
              placeholder="Your password"
            />
          </div>

          {authError && (
            <div role="alert" className="flex items-start gap-2 rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700">
              <AlertCircle size={16} className="shrink-0 mt-0.5" aria-hidden="true" />
              <span>{authError}</span>
            </div>
          )}

          <Button type="submit" disabled={loading || submitting} className="w-full justify-center">
            <LogIn size={16} aria-hidden="true" />
            {submitting ? 'Signing in…' : 'Sign in'}
          </Button>
        </form>
      </Card>
    </div>
  )
}
