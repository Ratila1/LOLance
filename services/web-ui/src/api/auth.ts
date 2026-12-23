export interface PlayerResponse {
  playerId: string
  email: string
  displayName: string
  emailVerified: boolean
}

export interface AuthResponse {
  accessToken: string
  tokenType: string
  expiresInSeconds: number
  refreshToken?: string
  refreshExpiresInSeconds?: number
  player: PlayerResponse
}

export interface RegisterResponse {
  message: string
  player: PlayerResponse
}

export interface ProblemResponse {
  type?: string
  title?: string
  status?: number
  detail?: string
  instance?: string
  code?: string
  traceId?: string
}

export class ApiError extends Error {
  status: number
  code?: string
  detail?: string

  constructor(status: number, message: string, code?: string, detail?: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.detail = detail
  }
}

async function parseJson<T>(res: Response): Promise<T> {
  const text = await res.text()
  if (!text) return {} as T
  return JSON.parse(text) as T
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(init?.headers ?? {}),
    },
  })

  if (!res.ok) {
    let problem: ProblemResponse | undefined
    try {
      problem = await parseJson<ProblemResponse>(res)
    } catch {
      // ignore parse error
    }
    const message = problem?.detail || problem?.title || `Request failed (${res.status})`
    throw new ApiError(res.status, message, problem?.code, problem?.detail)
  }

  return parseJson<T>(res)
}

export function register(payload: { email: string; password: string; displayName: string }) {
  return request<RegisterResponse>('/api/auth/register', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function login(payload: { email: string; password: string }) {
  return request<AuthResponse>('/api/auth/login', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function confirmEmail(email: string, code: string) {
  return request<AuthResponse>('/api/auth/confirm', {
    method: 'POST',
    body: JSON.stringify({ email, code }),
  })
}

export function refresh(refreshToken: string) {
  return request<AuthResponse>('/api/auth/refresh', {
    method: 'POST',
    body: JSON.stringify({ refreshToken }),
  })
}

export function logout(refreshToken: string) {
  return request<void>('/api/auth/logout', {
    method: 'POST',
    body: JSON.stringify({ refreshToken }),
  })
}

export async function resendVerification(email: string): Promise<void> {
  const res = await fetch(`/api/auth/resend-verification?email=${encodeURIComponent(email)}`, {
    method: 'POST',
  })

  if (!res.ok) {
    let problem: ProblemResponse | undefined
    try {
      problem = await parseJson<ProblemResponse>(res)
    } catch {
      // ignore parse error
    }
    const message = problem?.detail || problem?.title || `Request failed (${res.status})`
    throw new ApiError(res.status, message, problem?.code, problem?.detail)
  }
}

export interface PlayerMeResponse {
  playerId: string
  displayName: string
  kind: string
  email: string | null
  avatarUrl?: string | null
}

export function getMe(accessToken: string) {
  return request<PlayerMeResponse>(
    '/api/me',
    {
      method: 'GET',
      headers: {
        Authorization: `Bearer ${accessToken}`,
      },
    },
  )
}

export function updateAvatar(accessToken: string, avatarUrl: string | null) {
  return request<PlayerMeResponse>(
    '/api/me/avatar',
    {
      method: 'PUT',
      headers: {
        Authorization: `Bearer ${accessToken}`,
      },
      body: JSON.stringify({ avatarUrl }),
    },
  )
}

export function rotateApiKey(accessToken: string) {
  return request<{ apiKey: string; prefix: string; createdAt: string }>(
    '/api/me/api-key/rotate',
    {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${accessToken}`,
      },
    },
  )
}
