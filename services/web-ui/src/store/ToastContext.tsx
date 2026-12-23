import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { createPortal } from 'react-dom'

type ToastTone = 'info' | 'success' | 'error'

interface ToastOptions {
  tone?: ToastTone
  duration?: number
}

interface ToastItemData {
  id: number
  message: string
  tone: ToastTone
  duration: number
}

interface ToastContextValue {
  push: (message: string, options?: ToastOptions) => void
}

const ToastContext = createContext<ToastContextValue | null>(null)
const noopToast: ToastContextValue = { push: () => {} }

function ToastItem({ toast, onDismiss }: { toast: ToastItemData; onDismiss: (id: number) => void }) {
  const [paused, setPaused] = useState(false)
  const remainingRef = useRef(toast.duration)

  useEffect(() => {
    if (paused) return
    const startedAt = Date.now()
    const timer = window.setTimeout(() => onDismiss(toast.id), remainingRef.current)
    return () => {
      window.clearTimeout(timer)
      remainingRef.current = Math.max(0, remainingRef.current - (Date.now() - startedAt))
    }
  }, [paused, onDismiss, toast.id])

  return (
    <div
      className={`toast toast--${toast.tone}`}
      role="status"
      onMouseEnter={() => setPaused(true)}
      onMouseLeave={() => setPaused(false)}
      onFocus={() => setPaused(true)}
      onBlur={() => setPaused(false)}
    >
      <span>{toast.message}</span>
      <button
        type="button"
        className="toast__close"
        aria-label="Закрыть уведомление"
        onClick={() => onDismiss(toast.id)}
      >
        ×
      </button>
    </div>
  )
}

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<ToastItemData[]>([])
  const counterRef = useRef(0)

  const push = useCallback((message: string, options: ToastOptions = {}) => {
    const id = ++counterRef.current
    const next: ToastItemData = {
      id,
      message,
      tone: options.tone ?? 'info',
      duration: options.duration ?? 3200,
    }
    setToasts((prev) => [...prev.slice(-3), next])
  }, [])

  const dismiss = useCallback((id: number) => {
    setToasts((prev) => prev.filter((t) => t.id !== id))
  }, [])

  const value = useMemo(() => ({ push }), [push])

  return (
    <ToastContext.Provider value={value}>
      {children}
      {typeof document !== 'undefined' && createPortal(
        <div className="toast-region" aria-live="polite">
          {toasts.map((toast) => (
            <ToastItem key={toast.id} toast={toast} onDismiss={dismiss} />
          ))}
        </div>,
        document.body,
      )}
    </ToastContext.Provider>
  )
}

export function useToast(): ToastContextValue {
  return useContext(ToastContext) ?? noopToast
}
