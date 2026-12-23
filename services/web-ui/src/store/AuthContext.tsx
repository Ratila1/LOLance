import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import * as authApi from '@/api/auth'
import type { AuthResponse, PlayerMeResponse, PlayerResponse } from '@/api/auth'
import {
  ACCESS_TOKEN_KEY,
  REFRESH_TOKEN_KEY,
  getStoredRefreshToken,
  getStoredToken,
  refreshAccessToken,
  subscribeSession,
} from '@/api/session'

interface AuthUser {
  playerId: string
  email: string
  displayName: string
  kind?: string
  avatarUrl?: string | null
}

interface AuthContextValue {
  user: AuthUser | null
  token: string | null
  isAuthenticated: boolean
  login: (email: string, password: string) => Promise<void>
  register: (displayName: string, email: string, password: string) => Promise<string>
  confirmEmail: (email: string, code: string) => Promise<void>
  resendVerification: (email: string) => Promise<void>
  updateAvatar: (avatarUrl: string | null) => Promise<void>
  logout: () => void
}

const USER_KEY = 'lolance_auth_user'

const AuthContext = createContext<AuthContextValue | null>(null)

function userFromPlayer(player: PlayerResponse, kind?: string): AuthUser {
  return {
    playerId: player.playerId,
    email: player.email,
    displayName: player.displayName,
    kind,
  }
}

function userFromAuthResponse(res: AuthResponse): AuthUser {
  return userFromPlayer(res.player)
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => getStoredToken())
  const [user, setUser] = useState<AuthUser | null>(() => {
    const raw = localStorage.getItem(USER_KEY)
    if (!raw) return null
    try {
      return JSON.parse(raw) as AuthUser
    } catch {
      return null
    }
  })

  const persist = useCallback(
    (nextToken: string | null, nextUser: AuthUser | null, nextRefreshToken: string | null = null) => {
      setToken(nextToken)
      setUser(nextUser)
      if (nextToken) localStorage.setItem(ACCESS_TOKEN_KEY, nextToken)
      else localStorage.removeItem(ACCESS_TOKEN_KEY)
      if (nextRefreshToken) localStorage.setItem(REFRESH_TOKEN_KEY, nextRefreshToken)
      else localStorage.removeItem(REFRESH_TOKEN_KEY)
      if (nextUser) localStorage.setItem(USER_KEY, JSON.stringify(nextUser))
      else localStorage.removeItem(USER_KEY)
    },
    [],
  )

  const applyMe = useCallback((me: PlayerMeResponse) => {
    setUser((prev) => {
      const next: AuthUser = {
        playerId: me.playerId,
        email: me.email ?? prev?.email ?? '',
        displayName: me.displayName,
        kind: me.kind,
        avatarUrl: me.avatarUrl ?? null,
      }
      localStorage.setItem(USER_KEY, JSON.stringify(next))
      return next
    })
  }, [])

  // Keep the in-memory token/user in sync when another API client refreshes the session.
  useEffect(
    () =>
      subscribeSession((session) => {
        if (!session) {
          setToken(null)
          setUser(null)
          try {
            localStorage.removeItem(ACCESS_TOKEN_KEY)
            localStorage.removeItem(REFRESH_TOKEN_KEY)
            localStorage.removeItem(USER_KEY)
          } catch {
            // ignore storage errors
          }
          return
        }
        setToken(session.accessToken)
        const player = session.player
        if (player) {
          setUser((prev) => {
            const next: AuthUser = {
              playerId: player.playerId,
              email: player.email ?? prev?.email ?? '',
              displayName: player.displayName,
              kind: prev?.kind,
              avatarUrl: prev?.avatarUrl ?? null,
            }
            localStorage.setItem(USER_KEY, JSON.stringify(next))
            return next
          })
        }
      }),
    [],
  )

  const logout = useCallback(() => {
    const refreshToken = getStoredRefreshToken()
    persist(null, null)
    if (refreshToken) {
      void authApi.logout(refreshToken).catch(() => {
        // best-effort server-side revocation
      })
    }
  }, [persist])

  const login = useCallback(
    async (email: string, password: string) => {
      const res = await authApi.login({ email, password })
      persist(res.accessToken, userFromAuthResponse(res), res.refreshToken ?? null)
    },
    [persist],
  )

  const register = useCallback(async (displayName: string, email: string, password: string) => {
    const res = await authApi.register({ displayName, email, password })
    return res.message
  }, [])

  const confirmEmail = useCallback(
    async (email: string, code: string) => {
      const res = await authApi.confirmEmail(email, code)
      persist(res.accessToken, userFromAuthResponse(res), res.refreshToken ?? null)
    },
    [persist],
  )

  const resendVerification = useCallback(async (email: string) => {
    await authApi.resendVerification(email)
  }, [])

  const updateAvatar = useCallback(
    async (avatarUrl: string | null) => {
      const accessToken = token ?? getStoredToken()
      if (!accessToken) throw new Error('Authentication required')
      let me: PlayerMeResponse
      try {
        me = await authApi.updateAvatar(accessToken, avatarUrl)
      } catch (err) {
        const status = (err as { status?: number }).status
        if (status !== 401 && status !== 403) throw err
        const refreshed = await refreshAccessToken()
        if (!refreshed) throw err
        me = await authApi.updateAvatar(refreshed.accessToken, avatarUrl)
      }
      applyMe(me)
    },
    [token, applyMe],
  )

  // Validate stored token on mount, rotating the refresh token if the access token expired.
  useEffect(() => {
    if (!token) return
    let cancelled = false
    const validate = async () => {
      try {
        const me = await authApi.getMe(token)
        if (cancelled) return
        applyMe(me)
      } catch (err: unknown) {
        if (cancelled) return
        const status = (err as { status?: number }).status
        if (status !== 401 && status !== 403) return
        const refreshed = await refreshAccessToken()
        if (cancelled) return
        if (!refreshed && !getStoredToken()) {
          persist(null, null)
        }
      }
    }
    void validate()
    return () => {
      cancelled = true
    }
  }, [token, persist, applyMe])

  const value = useMemo<AuthContextValue>(
    () => ({
      user,
      token,
      isAuthenticated: Boolean(token && user),
      login,
      register,
      confirmEmail,
      resendVerification,
      updateAvatar,
      logout,
    }),
    [user, token, login, register, confirmEmail, resendVerification, updateAvatar, logout],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used within AuthProvider')
  return ctx
}
