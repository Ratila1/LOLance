export class GraphQLError extends Error {
  status?: number
  code?: string

  constructor(message: string, status?: number, code?: string) {
    super(message)
    this.name = 'GraphQLError'
    this.status = status
    this.code = code
  }
}

interface GraphQLResponse<T> {
  data?: T
  errors?: Array<{
    message: string
    extensions?: {
      code?: string
      status?: number
    }
  }>
}

const TOKEN_KEY = 'lolance_auth_token'

export function getStoredToken(): string | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage.getItem(TOKEN_KEY) : null
  } catch {
    return null
  }
}

export async function graphqlRequest<T>(
  query: string,
  variables?: Record<string, unknown>,
  options: { token?: string | null; signal?: AbortSignal } = {},
): Promise<T> {
  const token = options.token !== undefined ? options.token : getStoredToken()
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
  }
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }

  const res = await fetch('/graphql', {
    method: 'POST',
    headers,
    body: JSON.stringify({ query, variables }),
    signal: options.signal,
  })

  if (!res.ok) {
    let message = `Ошибка запроса (${res.status})`
    try {
      const body = (await res.json()) as { message?: string; detail?: string }
      if (body.message) message = body.message
      else if (body.detail) message = body.detail
    } catch {
      // ignore non-json error body
    }
    throw new GraphQLError(message, res.status)
  }

  const json = (await res.json()) as GraphQLResponse<T>
  if (json.errors && json.errors.length > 0) {
    const first = json.errors[0]
    throw new GraphQLError(
      first.message || 'Ошибка GraphQL',
      first.extensions?.status,
      first.extensions?.code,
    )
  }

  if (json.data === undefined) {
    throw new GraphQLError('Пустой ответ от GraphQL сервера')
  }

  return json.data
}
