import { ApiError, type ProblemResponse } from './auth'
import { getStoredToken } from './graphql'
import { refreshAccessToken } from './session'

export type SubscriptionType =
  | 'MARKET_PRICE_ABOVE'
  | 'MARKET_PRICE_BELOW'
  | 'PRICE_ABOVE'
  | 'PRICE_BELOW'
  | 'MY_TRADES'
  | 'NEWS'
  | 'DAILY_DIGEST'

export function isMarketPriceType(type: SubscriptionType): boolean {
  return type === 'MARKET_PRICE_ABOVE' || type === 'MARKET_PRICE_BELOW'
}

export function isTradePriceType(type: SubscriptionType): boolean {
  return type === 'PRICE_ABOVE' || type === 'PRICE_BELOW'
}

export function isPriceThresholdType(type: SubscriptionType): boolean {
  return isMarketPriceType(type) || isTradePriceType(type)
}

export interface CreateSubscriptionRequest {
  type: SubscriptionType
  ticker: string | null
  thresholdMinor: number | null
  oneShot?: boolean | null
}

export interface SubscriptionResponse {
  id: string
  type: SubscriptionType
  ticker: string | null
  thresholdMinor: number | null
  oneShot: boolean
  active: boolean
}

export interface TelegramLinkResponse {
  code: string | null
  expiresAt: string | null
  botUsername: string | null
}

export interface TelegramStatusResponse {
  linked: boolean
  chatIdMasked: string | null
  botUsername?: string | null
}

export interface DigestRunResponse {
  digestDay: string
  enqueuedCount: number
}

export interface DlqMessageEntry {
  payload: string
  headers: Record<string, unknown>
}

export interface DlqBrowseResponse {
  count: number
  messages: DlqMessageEntry[]
}

export interface DlqReplayResponse {
  replayedCount: number
}

export interface ParsedDlqNotification {
  notificationId?: string
  subscriptionId?: string
  playerId?: string
  chatId?: number | string
  kind?: string
  text?: string
  createdAt?: string
  attempt?: number
}

export const TICKER_REGEX = /^[A-Z0-9][A-Z0-9-]{0,14}[A-Z0-9]$/
export const MAX_ACTIVE_SUBSCRIPTIONS = 100

export const SUBSCRIPTION_TYPE_LABELS: Record<SubscriptionType, string> = {
  MARKET_PRICE_ABOVE: 'Рынок: цена выше порога',
  MARKET_PRICE_BELOW: 'Рынок: цена ниже порога',
  PRICE_ABOVE: 'Сделка: цена выше порога',
  PRICE_BELOW: 'Сделка: цена ниже порога',
  MY_TRADES: 'Мои сделки',
  NEWS: 'Новости',
  DAILY_DIGEST: 'Дневной дайджест',
}

export const SUBSCRIPTION_SOURCE_BADGE: Partial<Record<SubscriptionType, 'Рынок' | 'Сделка'>> = {
  MARKET_PRICE_ABOVE: 'Рынок',
  MARKET_PRICE_BELOW: 'Рынок',
  PRICE_ABOVE: 'Сделка',
  PRICE_BELOW: 'Сделка',
}

export const SUBSCRIPTION_TYPE_HINTS: Record<SubscriptionType, string> = {
  MARKET_PRICE_ABOVE:
    'Реагирует на расчётную рыночную цену (от хайпа и котировок), работает даже без сделок; для многоразовой подписки пауза между повторами 5 мин.',
  MARKET_PRICE_BELOW:
    'Реагирует на снижение расчётной рыночной цены, работает даже без сделок; для многоразовой подписки пауза между повторами 5 мин.',
  PRICE_ABOVE: 'Реагирует только на реальные сделки игроков на бирже (пересечение порога вверх между сделками).',
  PRICE_BELOW: 'Реагирует только на реальные сделки игроков на бирже (пересечение порога вниз между сделками).',
  MY_TRADES: 'Уведомления об исполнении ваших заявок (по конкретному тикеру или по всему портфелю).',
  NEWS: 'Публикация важных новостей по тикеру или по всему рынку.',
  DAILY_DIGEST: 'Ежедневная сводка портфеля и топ-движений рынка в 19:00.',
}

export function parseDlqPayload(raw: string): ParsedDlqNotification | null {
  try {
    const parsed = JSON.parse(raw) as unknown
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed as ParsedDlqNotification
    }
    return null
  } catch {
    return null
  }
}

async function parseBody<T>(res: Response): Promise<T> {
  const text = await res.text()
  if (!text.trim()) return undefined as T
  return JSON.parse(text) as T
}

async function requestNotification<T>(path: string, init: RequestInit = {}, token?: string | null): Promise<T> {
  const authToken = token !== undefined ? token : getStoredToken()
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...((init.headers as Record<string, string> | undefined) ?? {}),
  }
  if (authToken && !headers.Authorization) {
    headers.Authorization = `Bearer ${authToken}`
  }

  let res = await fetch(path, {
    ...init,
    headers,
  })

  if (!res.ok && res.status === 401 && token === undefined) {
    const refreshed = await refreshAccessToken()
    if (refreshed) {
      res = await fetch(path, {
        ...init,
        headers: {
          ...headers,
          Authorization: `Bearer ${refreshed.accessToken}`,
        },
      })
    }
  }

  if (!res.ok) {
    let problem: ProblemResponse | undefined
    try {
      problem = await parseBody<ProblemResponse>(res)
    } catch {
      // ignore non-json error response
    }
    const message = problem?.detail || problem?.title || `Ошибка запроса (${res.status})`
    throw new ApiError(res.status, message, problem?.code, problem?.detail)
  }

  return parseBody<T>(res)
}

async function requestAdmin<T>(path: string, adminToken: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(path, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      'X-Admin-Token': adminToken,
      ...((init.headers as Record<string, string> | undefined) ?? {}),
    },
  })

  if (!res.ok) {
    let problem: ProblemResponse | undefined
    try {
      problem = await parseBody<ProblemResponse>(res)
    } catch {
      // ignore non-json error response
    }
    const message = problem?.detail || problem?.title || `Ошибка админ-запроса (${res.status})`
    throw new ApiError(res.status, message, problem?.code, problem?.detail)
  }

  return parseBody<T>(res)
}

export function fetchSubscriptions(signal?: AbortSignal): Promise<SubscriptionResponse[]> {
  return requestNotification<SubscriptionResponse[]>('/api/subscriptions', {
    method: 'GET',
    signal,
  })
}

export function createSubscription(payload: CreateSubscriptionRequest): Promise<SubscriptionResponse> {
  return requestNotification<SubscriptionResponse>('/api/subscriptions', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function deleteSubscription(subscriptionId: string): Promise<void> {
  return requestNotification<void>(`/api/subscriptions/${encodeURIComponent(subscriptionId)}`, {
    method: 'DELETE',
  })
}

export function fetchTelegramStatus(signal?: AbortSignal): Promise<TelegramStatusResponse> {
  return requestNotification<TelegramStatusResponse>('/api/telegram/status', {
    method: 'GET',
    signal,
  })
}

export function fetchTelegramLink(): Promise<TelegramLinkResponse> {
  return requestNotification<TelegramLinkResponse>('/api/telegram/link', {
    method: 'GET',
  })
}

export function generateTelegramLink(): Promise<TelegramLinkResponse> {
  return requestNotification<TelegramLinkResponse>('/api/telegram/link', {
    method: 'POST',
  })
}

export function unlinkTelegram(): Promise<void> {
  return requestNotification<void>('/api/telegram/link', {
    method: 'DELETE',
  })
}

export function runAdminDigest(adminToken: string, day?: string): Promise<DigestRunResponse> {
  const query = day && day.trim() ? `?day=${encodeURIComponent(day.trim())}` : ''
  return requestAdmin<DigestRunResponse>(`/admin/digest/run${query}`, adminToken, {
    method: 'POST',
  })
}

export function fetchAdminDlq(adminToken: string, limit = 50): Promise<DlqBrowseResponse> {
  const clamped = Math.max(1, Math.min(500, Math.round(limit)))
  return requestAdmin<DlqBrowseResponse>(`/admin/dlq?limit=${clamped}`, adminToken, {
    method: 'GET',
  })
}

export function replayAllAdminDlq(adminToken: string): Promise<DlqReplayResponse> {
  return requestAdmin<DlqReplayResponse>('/admin/dlq/replay', adminToken, {
    method: 'POST',
  })
}

export function replayOneAdminDlq(adminToken: string, notificationId: string): Promise<void> {
  return requestAdmin<void>(`/admin/dlq/${encodeURIComponent(notificationId)}/replay`, adminToken, {
    method: 'POST',
  })
}
