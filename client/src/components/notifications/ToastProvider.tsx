import React, { useCallback, useMemo, useState } from 'react'
import * as ToastPrimitive from '@radix-ui/react-toast'
import { AlertCircle, AlertTriangle, CheckCircle2, Info, X } from 'lucide-react'
import { cn } from '@/lib/utils'
import { ToastContext } from './toast-context'
import type { ToastApi, ToastOptions, ToastVariant } from './toast-context'

interface ToastRecord extends ToastOptions {
  id: string
  variant: ToastVariant
}

const MAX_VISIBLE_TOASTS = 4

const variantStyles: Record<ToastVariant, { container: string; icon: string; Icon: typeof Info }> = {
  success: {
    container: 'border-sage-200 bg-sage-50',
    icon: 'text-sage-600',
    Icon: CheckCircle2,
  },
  error: {
    container: 'border-red-200 bg-red-50',
    icon: 'text-red-600',
    Icon: AlertCircle,
  },
  warning: {
    container: 'border-amber-200 bg-amber-50',
    icon: 'text-amber-600',
    Icon: AlertTriangle,
  },
  info: {
    container: 'border-sky-200 bg-sky-50',
    icon: 'text-sky-600',
    Icon: Info,
  },
}

let toastSequence = 0

function ToastItem({ item, onDismiss }: { item: ToastRecord; onDismiss: (id: string) => void }) {
  const [open, setOpen] = useState(true)
  const { container, icon, Icon } = variantStyles[item.variant] ?? variantStyles.info
  const duration = item.duration ?? (item.variant === 'error' ? 8000 : 5000)
  const urgent = item.variant === 'error' || item.variant === 'warning'

  return (
    <ToastPrimitive.Root
      open={open}
      onOpenChange={value => {
        setOpen(value)
        if (!value) onDismiss(item.id)
      }}
      duration={duration}
      type={urgent ? 'foreground' : 'background'}
      className={cn(
        'toast-root pointer-events-auto flex w-full items-start gap-3 rounded-2xl border p-4 shadow-card-hover',
        container,
      )}
    >
      <Icon size={18} className={cn('mt-0.5 shrink-0', icon)} aria-hidden="true" />
      <div className="min-w-0 flex-1">
        <ToastPrimitive.Title className="text-sm font-semibold text-gray-900">
          {item.title}
        </ToastPrimitive.Title>
        {item.description && (
          <ToastPrimitive.Description className="mt-0.5 text-xs leading-relaxed text-gray-600">
            {item.description}
          </ToastPrimitive.Description>
        )}
      </div>
      <ToastPrimitive.Close
        aria-label="Dismiss notification"
        className="shrink-0 rounded-lg p-1 text-gray-400 transition-colors hover:bg-white/60 hover:text-gray-700 focus:outline-none focus:ring-2 focus:ring-honey-400"
      >
        <X size={14} aria-hidden="true" />
      </ToastPrimitive.Close>
    </ToastPrimitive.Root>
  )
}

/** Radix-based toast provider mounted once at the app root for action feedback. */
export function ToastProvider({ children }: { children: React.ReactNode }) {
  const [toasts, setToasts] = useState<ToastRecord[]>([])

  const dismiss = useCallback((id: string) => {
    setToasts(current => current.filter(item => item.id !== id))
  }, [])

  const toast = useCallback((options: ToastOptions) => {
    const id = `toast-${++toastSequence}`
    const variant = options.variant ?? 'info'
    setToasts(current => [...current.slice(-(MAX_VISIBLE_TOASTS - 1)), { ...options, id, variant }])
    return id
  }, [])

  const api = useMemo<ToastApi>(() => ({
    toast,
    success: (title, description) => toast({ title, description, variant: 'success' }),
    error: (title, description) => toast({ title, description, variant: 'error' }),
    info: (title, description) => toast({ title, description, variant: 'info' }),
    warning: (title, description) => toast({ title, description, variant: 'warning' }),
    dismiss,
  }), [toast, dismiss])

  return (
    <ToastContext.Provider value={api}>
      <ToastPrimitive.Provider swipeDirection="right" label="Notification">
        {children}
        {toasts.map(item => <ToastItem key={item.id} item={item} onDismiss={dismiss} />)}
        <ToastPrimitive.Viewport className="fixed bottom-0 right-0 z-[100] flex max-h-screen w-full flex-col gap-2 p-4 sm:max-w-sm" />
      </ToastPrimitive.Provider>
    </ToastContext.Provider>
  )
}
