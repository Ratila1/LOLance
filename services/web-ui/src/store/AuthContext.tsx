import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import * as authApi from '@/api/auth'
import type { AuthResponse, PlayerMeResponse, PlayerResponse } from '@/api/auth'
import {
  ACCESS_TOKEN_KEY,
  REFRESH_TOKEN_KEY,
  USER_KEY,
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

function readStorage(key: string): string | null {
  try {
    return typeof localStorage === 'undefined' ? null : localStorage.getItem(key)
  } catch {
    return null
  }
}

function writeStorage(key: string, value: string | null) {
  try {
    if (typeof localStorage === 'undefined') return
    if (value === null) localStorage.removeItem(key)
    else localStorage.setItem(key, value)
  } catch {
    // хранилище может быть недоступно (приватный режим, квота) — не роняем приложение
  }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => getStoredToken())
  const [refreshToken, setRefreshToken] = useState<string | null>(() => getStoredRefreshToken())
  const [user, setUser] = useState<AuthUser | null>(() => {
    const raw = readStorage(USER_KEY)
    if (!raw) return null
    try {
      return JSON.parse(raw) as AuthUser
    } catch {
      return null
    }
  })

  // Персистим только как побочный эффект, а не внутри setState-апдейтеров.
  useEffect(() => {
    writeStorage(ACCESS_TOKEN_KEY, token)
    writeStorage(REFRESH_TOKEN_KEY, refreshToken)
    writeStorage(USER_KEY, user ? JSON.stringify(user) : null)
  }, [token, refreshToken, user])

  const persist = useCallback(
    (nextToken: string | null, nextUser: AuthUser | null, nextRefreshToken: string | null = null) => {
      setToken(nextToken)
      setUser(nextUser)
      setRefreshToken(nextRefreshToken)
    },
    [],
  )

  const applyMe = useCallback((me: PlayerMeResponse) => {
    setUser((prev) => ({
      playerId: me.playerId,
      email: me.email ?? prev?.email ?? '',
      displayName: me.displayName,
      kind: me.kind,
      avatarUrl: me.avatarUrl ?? null,
    }))
  }, [])

  // Keep the in-memory session in sync when another API client refreshes the token.
  useEffect(
    () =>
      subscribeSession((session) => {
        if (!session) {
          setToken(null)
          setRefreshToken(null)
          setUser(null)
          return
        }
        setToken(session.accessToken)
        setRefreshToken(session.refreshToken)
        const player = session.player
        if (player) {
          setUser((prev) => ({
            playerId: player.playerId,
            email: player.email ?? prev?.email ?? '',
            displayName: player.displayName,
            kind: prev?.kind,
            avatarUrl: prev?.avatarUrl ?? null,
          }))
        }
      }),
    [],
  )

  const logout = useCallback(() => {
    const currentRefreshToken = refreshToken ?? getStoredRefreshToken()
    persist(null, null, null)
    if (currentRefreshToken) {
      void authApi.logout(currentRefreshToken).catch(() => {
        // best-effort server-side revocation
      })
    }
  }, [persist, refreshToken])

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
          persist(null, null, null)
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
