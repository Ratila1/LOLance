export const ACCESS_TOKEN_KEY = 'lolance_auth_token'
export const REFRESH_TOKEN_KEY = 'lolance_refresh_token'
export const USER_KEY = 'lolance_auth_user'

export interface SessionPlayer {
  playerId: string
  email: string | null
  displayName: string
  emailVerified: boolean
}

export interface RefreshedSession {
  accessToken: string
  refreshToken: string
  expiresInSeconds?: number
  refreshExpiresInSeconds?: number
  player?: SessionPlayer
}

type SessionListener = (session: RefreshedSession | null) => void

const listeners = new Set<SessionListener>()
let refreshInFlight: Promise<RefreshedSession | null> | null = null

function notify(session: RefreshedSession | null): void {
  for (const listener of listeners) {
    listener(session)
  }
}

export function getStoredToken(): string | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage.getItem(ACCESS_TOKEN_KEY) : null
  } catch {
    return null
  }
}

export function getStoredRefreshToken(): string | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage.getItem(REFRESH_TOKEN_KEY) : null
  } catch {
    return null
  }
}

export function saveTokens(accessToken: string, refreshToken?: string | null): void {
  try {
    localStorage.setItem(ACCESS_TOKEN_KEY, accessToken)
    if (refreshToken) localStorage.setItem(REFRESH_TOKEN_KEY, refreshToken)
    else localStorage.removeItem(REFRESH_TOKEN_KEY)
  } catch {
    // ignore storage errors
  }
}

export function clearSessionTokens(): void {
  try {
    localStorage.removeItem(ACCESS_TOKEN_KEY)
    localStorage.removeItem(REFRESH_TOKEN_KEY)
  } catch {
    // ignore storage errors
  }
  notify(null)
}

export function subscribeSession(listener: SessionListener): () => void {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

export function refreshAccessToken(): Promise<RefreshedSession | null> {
  if (refreshInFlight) return refreshInFlight
  const refreshToken = getStoredRefreshToken()
  if (!refreshToken) return Promise.resolve(null)

  refreshInFlight = (async () => {
    try {
      const res = await fetch('/api/auth/refresh', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken }),
      })
      if (!res.ok) {
        if (res.status === 400 || res.status === 401) {
          clearSessionTokens()
        }
        return null
      }
      const data = (await res.json()) as Partial<RefreshedSession>
      if (!data.accessToken || !data.refreshToken) {
        clearSessionTokens()
        return null
      }
      const session: RefreshedSession = {
        ...data,
        accessToken: data.accessToken,
        refreshToken: data.refreshToken,
      }
      saveTokens(session.accessToken, session.refreshToken)
      notify(session)
      return session
    } catch {
      return null
    } finally {
      refreshInFlight = null
    }
  })()

  return refreshInFlight
}
