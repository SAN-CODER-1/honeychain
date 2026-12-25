import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { Session, User } from '@supabase/supabase-js'
import { supabase } from '@/lib/supabase'
import { NO_INTERNET_MESSAGE } from '@/lib/apiClient'
import { queryClient } from '@/lib/queryClient'

interface AuthContextType {
  session: Session | null
  user: User | null
  loading: boolean
  error: string | null
  signIn: (email: string, password: string) => Promise<void>
  signOut: () => Promise<void>
}

const AuthContext = createContext<AuthContextType | null>(null)

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [session, setSession] = useState<Session | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let active = true

    supabase.auth.getSession()
      .then(({ data }) => { if (active) setSession(data.session) })
      .catch((err: unknown) => {
        if (active) setError(err instanceof Error ? err.message : 'Unable to restore session')
      })
      .finally(() => { if (active) setLoading(false) })

    const { data: { subscription } } = supabase.auth.onAuthStateChange((_event, nextSession) => {
      if (!active) return
      setSession(nextSession)
      setLoading(false)
    })

    return () => {
      active = false
      subscription.unsubscribe()
    }
  }, [])

  const signIn = useCallback(async (email: string, password: string) => {
    setError(null)
    if (typeof navigator !== 'undefined' && navigator.onLine === false) {
      setError(NO_INTERNET_MESSAGE)
      throw new Error(NO_INTERNET_MESSAGE)
    }
    setLoading(true)
    try {
      const { data, error: signInError } = await supabase.auth.signInWithPassword({ email, password })
      if (signInError) throw signInError
      setSession(data.session)
    } catch (err) {
      const raw = err instanceof Error ? err.message : 'Sign in failed'
      const message = typeof navigator !== 'undefined' && navigator.onLine === false
        ? NO_INTERNET_MESSAGE
        : raw
      setError(message)
      throw err
    } finally {
      setLoading(false)
    }
  }, [])

  const signOut = useCallback(async () => {
    setError(null)
    queryClient.clear()
    const { error: signOutError } = await supabase.auth.signOut()
    if (signOutError) {
      setError(signOutError.message)
      throw signOutError
    }
    setSession(null)
  }, [])

  const value = useMemo<AuthContextType>(() => ({
    session,
    user: session?.user ?? null,
    loading,
    error,
    signIn,
    signOut,
  }), [session, loading, error, signIn, signOut])

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextType {
  const context = useContext(AuthContext)
  if (!context) throw new Error('useAuth must be used within an AuthProvider')
  return context
}
