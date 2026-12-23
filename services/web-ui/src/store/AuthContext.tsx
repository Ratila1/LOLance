import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import * as authApi from '@/api/auth'
import type { AuthResponse, PlayerResponse } from '@/api/auth'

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

const TOKEN_KEY = 'lolance_auth_token'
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
  const [token, setToken] = useState<string | null>(() => readStorage(TOKEN_KEY))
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
    writeStorage(TOKEN_KEY, token)
    writeStorage(USER_KEY, user ? JSON.stringify(user) : null)
  }, [token, user])

  const persist = useCallback((nextToken: string | null, nextUser: AuthUser | null) => {
    setToken(nextToken)
    setUser(nextUser)
  }, [])

  const logout = useCallback(() => {
    persist(null, null)
  }, [persist])

  const login = useCallback(async (email: string, password: string) => {
    const res = await authApi.login({ email, password })
    persist(res.accessToken, userFromAuthResponse(res))
  }, [persist])

  const register = useCallback(async (displayName: string, email: string, password: string) => {
    const res = await authApi.register({ displayName, email, password })
    return res.message
  }, [])

  const confirmEmail = useCallback(async (email: string, code: string) => {
    const res = await authApi.confirmEmail(email, code)
    persist(res.accessToken, userFromAuthResponse(res))
  }, [persist])

  const resendVerification = useCallback(async (email: string) => {
    await authApi.resendVerification(email)
  }, [])

  const updateAvatar = useCallback(async (avatarUrl: string | null) => {
    if (!token) throw new Error('Authentication required')
    const me = await authApi.updateAvatar(token, avatarUrl)
    setUser((prev) => ({
      playerId: me.playerId,
      email: me.email ?? prev?.email ?? '',
      displayName: me.displayName,
      kind: me.kind,
      avatarUrl: me.avatarUrl ?? null,
    }))
  }, [token])

  // Validate stored token on mount (best-effort).
  useEffect(() => {
    if (!token) return
    let cancelled = false
    authApi.getMe(token)
      .then((me) => {
        if (cancelled) return
        setUser((prev) => ({
          playerId: me.playerId,
          email: me.email ?? prev?.email ?? '',
          displayName: me.displayName,
          kind: me.kind,
          avatarUrl: me.avatarUrl ?? null,
        }))
      })
      .catch((err: unknown) => {
        if (cancelled) return
        const status = (err as { status?: number }).status
        if (status === 401 || status === 403) {
          persist(null, null)
        }
      })
    return () => {
      cancelled = true
    }
  }, [token, persist])

  const value = useMemo<AuthContextValue>(() => ({
    user,
    token,
    isAuthenticated: Boolean(token && user),
    login,
    register,
    confirmEmail,
    resendVerification,
    updateAvatar,
    logout,
  }), [user, token, login, register, confirmEmail, resendVerification, updateAvatar, logout])

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used within AuthProvider')
  return ctx
}
