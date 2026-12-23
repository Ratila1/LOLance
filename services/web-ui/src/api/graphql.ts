import { getStoredToken, refreshAccessToken } from './session'

export { getStoredToken }

export class GraphQLError extends Error {
  status?: number
  code?: string
  traceId?: string

  constructor(message: string, status?: number, code?: string, traceId?: string) {
    super(message)
    this.name = 'GraphQLError'
    this.status = status
    this.code = code
    this.traceId = traceId
  }
}

interface GraphQLResponse<T> {
  data?: T
  errors?: Array<{
    message: string
    extensions?: {
      code?: string
      status?: number
      httpStatus?: number
      title?: string
      detail?: string
      traceId?: string
    }
  }>
}

export async function graphqlRequest<T>(
  query: string,
  variables?: Record<string, unknown>,
  options: { token?: string | null; signal?: AbortSignal } = {},
): Promise<T> {
  const explicitToken = options.token !== undefined
  let token = explicitToken ? options.token : getStoredToken()

  const send = (authToken: string | null | undefined) => {
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
    }
    if (authToken) {
      headers.Authorization = `Bearer ${authToken}`
    }
    return fetch('/graphql', {
      method: 'POST',
      headers,
      body: JSON.stringify({ query, variables }),
      signal: options.signal,
    })
  }

  let res = await send(token)
  if (res.status === 401 && !explicitToken) {
    const refreshed = await refreshAccessToken()
    if (refreshed) {
      token = refreshed.accessToken
      res = await send(token)
    }
  }

  if (!res.ok) {
    let message = `Ошибка запроса (${res.status})`
    let status = res.status
    let code: string | undefined
    let traceId: string | undefined
    try {
      const body = (await res.json()) as {
        message?: string
        detail?: string
        title?: string
        status?: number
        code?: string
        traceId?: string
      }
      if (body.message) message = body.message
      else if (body.detail) message = body.detail
      else if (body.title) message = body.title
      if (typeof body.status === 'number') status = body.status
      code = body.code
      traceId = body.traceId
    } catch {
      // ignore non-json error body
    }
    throw new GraphQLError(message, status, code, traceId)
  }

  const json = (await res.json()) as GraphQLResponse<T>
  if (json.errors && json.errors.length > 0) {
    const first = json.errors[0]
    const extensions = first.extensions
    const status =
      typeof extensions?.status === 'number'
        ? extensions.status
        : typeof extensions?.httpStatus === 'number'
          ? extensions.httpStatus
          : undefined
    const message = first.message || extensions?.detail || extensions?.title || 'Ошибка GraphQL'
    throw new GraphQLError(message, status, extensions?.code, extensions?.traceId)
  }

  if (json.data === undefined) {
    throw new GraphQLError('Пустой ответ от GraphQL сервера')
  }

  return json.data
}
