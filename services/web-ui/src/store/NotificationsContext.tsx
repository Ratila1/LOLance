import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import {
  createSubscription,
  deleteSubscription,
  fetchSubscriptions,
  fetchTelegramStatus,
  type CreateSubscriptionRequest,
  type SubscriptionResponse,
  type TelegramStatusResponse,
} from '@/api/notifications'
import { useAuth } from '@/store/AuthContext'

interface NotificationsContextValue {
  subscriptions: SubscriptionResponse[]
  telegramStatus: TelegramStatusResponse | null
  loading: boolean
  error: string | null
  refresh: () => Promise<void>
  refreshTelegramStatus: () => Promise<void>
  setTelegramStatus: (status: TelegramStatusResponse | null) => void
  subscribe: (payload: CreateSubscriptionRequest) => Promise<SubscriptionResponse>
  unsubscribe: (subscriptionId: string) => Promise<void>
  activeCountForTicker: (ticker: string) => number
  subscriptionsForTicker: (ticker: string) => SubscriptionResponse[]
}

const NotificationsContext = createContext<NotificationsContextValue | null>(null)

export function NotificationsProvider({ children }: { children: ReactNode }) {
  const { isAuthenticated, token } = useAuth()
  const [subscriptions, setSubscriptions] = useState<SubscriptionResponse[]>([])
  const [telegramStatus, setTelegramStatus] = useState<TelegramStatusResponse | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const refresh = useCallback(async () => {
    if (!isAuthenticated || !token) {
      setSubscriptions([])
      setTelegramStatus(null)
      setError(null)
      return
    }
    setLoading(true)
    setError(null)
    try {
      const [subs, tg] = await Promise.all([
        fetchSubscriptions(),
        fetchTelegramStatus().catch(() => null),
      ])
      setSubscriptions(Array.isArray(subs) ? subs : [])
      if (tg && typeof tg.linked === 'boolean') {
        setTelegramStatus(tg)
      }
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить подписки.')
    } finally {
      setLoading(false)
    }
  }, [isAuthenticated, token])

  const refreshTelegramStatus = useCallback(async () => {
    if (!isAuthenticated || !token) {
      setTelegramStatus(null)
      return
    }
    try {
      const tg = await fetchTelegramStatus()
      if (tg && typeof tg.linked === 'boolean') {
        setTelegramStatus(tg)
      }
    } catch {
      // keep previous status on transient error
    }
  }, [isAuthenticated, token])

  useEffect(() => {
    if (!isAuthenticated || !token) {
      setSubscriptions([])
      setTelegramStatus(null)
      setError(null)
      setLoading(false)
      return
    }
    let cancelled = false
    setLoading(true)
    setError(null)
    Promise.all([
      fetchSubscriptions(),
      fetchTelegramStatus().catch(() => null),
    ])
      .then(([subs, tg]) => {
        if (cancelled) return
        setSubscriptions(Array.isArray(subs) ? subs : [])
        if (tg && typeof tg.linked === 'boolean') {
          setTelegramStatus(tg)
        }
      })
      .catch((err: unknown) => {
        if (cancelled) return
        setError(err instanceof Error ? err.message : 'Не удалось загрузить подписки.')
      })
      .finally(() => {
        if (!cancelled) setLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [isAuthenticated, token])

  const subscribe = useCallback(async (payload: CreateSubscriptionRequest) => {
    const created = await createSubscription(payload)
    setSubscriptions((prev) => [created, ...prev.filter((s) => s.id !== created.id)])
    return created
  }, [])

  const unsubscribe = useCallback(async (subscriptionId: string) => {
    await deleteSubscription(subscriptionId)
    setSubscriptions((prev) => prev.filter((s) => s.id !== subscriptionId))
  }, [])

  const subscriptionsForTicker = useCallback(
    (ticker: string) => {
      const needle = ticker.trim().toUpperCase()
      if (!needle) return []
      return subscriptions.filter((s) => (s.ticker ?? '').toUpperCase() === needle)
    },
    [subscriptions],
  )

  const activeCountForTicker = useCallback(
    (ticker: string) => {
      const needle = ticker.trim().toUpperCase()
      if (!needle) return 0
      return subscriptions.filter((s) => s.active && (s.ticker ?? '').toUpperCase() === needle).length
    },
    [subscriptions],
  )

  const value = useMemo<NotificationsContextValue>(
    () => ({
      subscriptions,
      telegramStatus,
      loading,
      error,
      refresh,
      refreshTelegramStatus,
      setTelegramStatus,
      subscribe,
      unsubscribe,
      activeCountForTicker,
      subscriptionsForTicker,
    }),
    [
      subscriptions,
      telegramStatus,
      loading,
      error,
      refresh,
      refreshTelegramStatus,
      subscribe,
      unsubscribe,
      activeCountForTicker,
      subscriptionsForTicker,
    ],
  )

  return <NotificationsContext.Provider value={value}>{children}</NotificationsContext.Provider>
}

export function useNotifications(): NotificationsContextValue {
  const ctx = useContext(NotificationsContext)
  if (!ctx) throw new Error('useNotifications must be used within NotificationsProvider')
  return ctx
}
