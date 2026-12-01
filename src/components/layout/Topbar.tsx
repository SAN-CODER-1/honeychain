import React, { useState, useRef, useEffect } from 'react'
import { useNavigate } from 'react-router-dom'
import { Search, Bell, ChevronDown, UserRound, LogOut } from 'lucide-react'
import { useAuth } from '@/contexts/AuthContext'
import { useApiary } from '@/contexts/ApiaryContext'
import { useApiaries, useHives } from '@/hooks/useData'
import { useProfile } from '@/hooks/useProfile'
import { MobileSidebar } from './Sidebar'

function GlobalSearch() {
  const [query, setQuery] = useState('')
  const [results, setResults] = useState<{ type: string; label: string; sub: string; to: string }[]>([])
  const [open, setOpen] = useState(false)
  const navigate = useNavigate()
  const ref = useRef<HTMLDivElement>(null)
  const { data: hives } = useHives()

  useEffect(() => {
    function handler(e: MouseEvent) {
      if (ref.current && !ref.current.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('mousedown', handler)
    return () => document.removeEventListener('mousedown', handler)
  }, [])

  useEffect(() => {
    if (!query.trim()) { setResults([]); setOpen(false); return }
    const q = query.toLowerCase()
    const found: typeof results = []

    hives.forEach(hive => {
      if (hive.hive_code.toLowerCase().includes(q) || hive.name.toLowerCase().includes(q)) {
        found.push({ type: 'Hive', label: hive.hive_code, sub: hive.name, to: `/hives/${hive.id}` })
      }
    })
    const apiaries = new Map<string, { name: string; location: string }>()
    hives.forEach(hive => {
      if (hive.apiary) apiaries.set(hive.apiary.id, hive.apiary)
    })
    apiaries.forEach(apiary => {
      if (apiary.name.toLowerCase().includes(q) || apiary.location.toLowerCase().includes(q)) {
        found.push({ type: 'Apiary', label: apiary.name, sub: apiary.location, to: '/' })
      }
    })

    setResults(found.slice(0, 8))
    setOpen(true)
  }, [query, hives])

  return (
    <div ref={ref} className="relative hidden sm:block">
      <div className="relative">
        <Search size={15} className="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400" />
        <input
          value={query}
          onChange={e => setQuery(e.target.value)}
          placeholder="Search hives and apiaries…"
          className="pl-9 pr-4 py-2 rounded-xl border border-gray-200 bg-gray-50 text-sm text-gray-800 placeholder-gray-400 w-72 focus:outline-none focus:ring-2 focus:ring-honey-400 focus:bg-white transition-all"
        />
      </div>
      {open && results.length > 0 && (
        <div className="absolute top-full mt-2 left-0 w-72 bg-white rounded-2xl shadow-card-hover border border-gray-100 overflow-hidden z-50">
          {results.map((r, i) => (
            <button
              key={i}
              onClick={() => { navigate(r.to); setQuery(''); setOpen(false) }}
              className="w-full flex items-center gap-3 px-4 py-3 hover:bg-honey-50 text-left transition-colors"
            >
              <span className="text-xs bg-honey-100 text-honey-700 px-2 py-0.5 rounded-full font-medium shrink-0">{r.type}</span>
              <div className="min-w-0">
                <div className="font-medium text-gray-900 text-sm truncate">{r.label}</div>
                <div className="text-xs text-gray-400 truncate">{r.sub}</div>
              </div>
            </button>
          ))}
        </div>
      )}
    </div>
  )
}

function ApiarySelector() {
  const { data: apiaries } = useApiaries()
  const { selectedApiaryId, setSelectedApiaryId } = useApiary()

  return (
    <div className="relative flex items-center gap-1">
      <select
        value={selectedApiaryId ?? ''}
        onChange={e => setSelectedApiaryId(e.target.value || null)}
        className="appearance-none pl-3 pr-8 py-2 rounded-xl border border-gray-200 bg-white text-sm text-gray-700 font-medium focus:outline-none focus:ring-2 focus:ring-honey-400 cursor-pointer max-w-[180px]"
      >
        <option value="">All Apiaries</option>
        {apiaries.map(a => (
          <option key={a.id} value={a.id}>{a.name}</option>
        ))}
      </select>
      <ChevronDown size={14} className="absolute right-2 text-gray-400 pointer-events-none" />
    </div>
  )
}

function NotificationBell() {
  return (
    <button className="relative p-2 rounded-xl hover:bg-gray-100 text-gray-500 transition-colors">
      <Bell size={18} />
      <span className="absolute top-1.5 right-1.5 w-2 h-2 bg-red-500 rounded-full" />
    </button>
  )
}

function UserMenu() {
  const { session, signOut } = useAuth()
  const { data: profile } = useProfile()
  const navigate = useNavigate()
  const [open, setOpen] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const ref = useRef<HTMLDivElement>(null)

  useEffect(() => {
    function handler(event: MouseEvent) {
      if (ref.current && !ref.current.contains(event.target as Node)) setOpen(false)
    }
    document.addEventListener('mousedown', handler)
    return () => document.removeEventListener('mousedown', handler)
  }, [])

  if (!session) return null

  const displayName = profile?.full_name?.trim() || profile?.email || session.user.email || 'Account'
  const email = profile?.email || session.user.email || ''

  return (
    <div ref={ref} className="relative">
      <button
        type="button"
        onClick={() => setOpen(value => !value)}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-label="Open user menu"
        className="flex items-center gap-2 px-2 py-1.5 rounded-xl hover:bg-gray-100 transition-colors focus:outline-none focus:ring-2 focus:ring-honey-400"
      >
        <span className="w-7 h-7 bg-honey-100 rounded-full flex items-center justify-center">
          <UserRound size={14} className="text-honey-600" />
        </span>
        <span className="hidden md:inline max-w-[140px] truncate text-sm font-medium text-gray-700">{displayName}</span>
        <ChevronDown size={14} className="text-gray-400" aria-hidden="true" />
      </button>

      {open && (
        <div role="menu" className="absolute right-0 top-full mt-2 w-60 bg-white rounded-2xl shadow-card-hover border border-gray-100 overflow-hidden z-50">
          <div className="px-4 py-3 border-b border-gray-100">
            <p className="font-semibold text-sm text-gray-900 truncate" title={displayName}>{displayName}</p>
            <p className="text-xs text-gray-400 truncate" title={email}>{email}</p>
          </div>
          <button
            type="button"
            role="menuitem"
            onClick={() => { setOpen(false); navigate('/profile') }}
            className="w-full flex items-center gap-2 px-4 py-3 text-left text-sm text-gray-700 hover:bg-honey-50 transition-colors"
          >
            <UserRound size={15} aria-hidden="true" /> My profile
          </button>
          <button
            type="button"
            role="menuitem"
            onClick={() => {
              setOpen(false)
              signOut().catch((err: unknown) => {
                setError(err instanceof Error ? err.message : 'Unable to sign out')
              })
            }}
            className="w-full flex items-center gap-2 px-4 py-3 text-left text-sm text-gray-700 hover:bg-gray-50 transition-colors"
          >
            <LogOut size={15} aria-hidden="true" /> Sign out
          </button>
        </div>
      )}
      {error && <span role="alert" className="sr-only">{error}</span>}
    </div>
  )
}

export function Topbar() {
  return (
    <header className="h-16 bg-white border-b border-gray-100 flex items-center px-4 gap-4 sticky top-0 z-40">
      <MobileSidebar />
      <div className="flex-1 flex items-center gap-3">
        <GlobalSearch />
      </div>
      <div className="flex items-center gap-2">
        <ApiarySelector />
        <NotificationBell />
        <UserMenu />
      </div>
    </header>
  )
}
