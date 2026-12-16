export type MemeSourceType =
  | 'TELEGRAM_MEMACHH'
  | 'TELEGRAM_ITHUMOR'
  | 'TELEGRAM_TWITT_OTA'
  | 'TELEGRAM_RETRA'
  | 'PINTEREST'
  | 'STARTER'
  | 'MANUAL'

export type TrendPhaseType = 'RISING' | 'PEAK' | 'COOLING' | 'STABLE'
export type ForecastDirectionType = 'UP' | 'DOWN' | 'STABLE'
export type MemeStatusType = 'ACTIVE' | 'ARCHIVED'

export interface MemeApiItem {
  id: string
  ticker: string
  title: string
  description: string | null
  imageUrl: string
  contentType: string
  fileSizeBytes: number | null
  source: MemeSourceType
  sourceChannel: string | null
  viralityScore: number
  trendPhase: TrendPhaseType
  status: MemeStatusType
  viewsCount?: number
  likesCount?: number
  repostsCount?: number
  commentsCount?: number
  forecastScore?: number
  forecastDirection?: ForecastDirectionType
  tags: string[]
  createdAt: string
  updatedAt: string
}

export interface MemeCommentApiItem {
  id: number
  author: string
  text: string
  createdAt: string
}

export interface MemeCommentPageResponse {
  content: MemeCommentApiItem[]
  totalElements: number
  totalPages: number
  number: number
  size: number
  last: boolean
  first: boolean
}

export interface MemeAnalyticsApiResponse {
  memeId: string
  ticker: string
  viewsCount: number
  likesCount: number
  repostsCount: number
  commentsCount: number
  viralityScore: number
  trendPhase: TrendPhaseType
  forecastScore: number
  forecastDirection: ForecastDirectionType
  history: ViralitySnapshotApiItem[]
}

export interface ViralitySnapshotApiItem {
  id: number
  viralityScore: number
  velocity: number
  syntheticViews: number
  syntheticReactions: number
  phase: TrendPhaseType
  recordedAt: string
}

export interface MemeDetailApiResponse {
  meme: MemeApiItem
  history: ViralitySnapshotApiItem[]
}

export interface MemePageResponse {
  content: MemeApiItem[]
  totalElements: number
  totalPages: number
  number: number
  size: number
  last: boolean
  first: boolean
}

export interface CreateMemePayload {
  ticker: string
  title: string
  description?: string
  imagePath: string
  contentType: string
  fileSizeBytes?: number
  tags?: string[]
}

export interface FetchMemesParams {
  page?: number
  size?: number
  sort?: string
  tags?: string[]
  signal?: AbortSignal
}

const BASE_URL = '/api/v1/memes'

async function parseResponse<T>(res: Response): Promise<T> {
  if (!res.ok) {
    let message = `Ошибка запроса (${res.status})`
    try {
      const err = (await res.json()) as { message?: string; detail?: string }
      if (err.message) message = err.message
      else if (err.detail) message = err.detail
    } catch {
      // ignore non-json error body
    }
    throw new Error(message)
  }
  return (await res.json()) as T
}

export async function fetchMemes(params: FetchMemesParams = {}): Promise<MemePageResponse> {
  const search = new URLSearchParams()
  if (params.page !== undefined) search.set('page', String(params.page))
  if (params.size !== undefined) search.set('size', String(params.size))
  if (params.sort) search.set('sort', params.sort)
  if (params.tags && params.tags.length > 0) {
    params.tags.forEach((tag) => search.append('tags', tag))
  }

  const query = search.toString()
  const res = await fetch(query ? `${BASE_URL}?${query}` : BASE_URL, {
    method: 'GET',
    signal: params.signal,
  })
  return parseResponse<MemePageResponse>(res)
}

export async function fetchMemeDetail(id: string, historyLimit = 20): Promise<MemeDetailApiResponse> {
  const res = await fetch(`${BASE_URL}/${encodeURIComponent(id)}/detail?historyLimit=${historyLimit}`)
  return parseResponse<MemeDetailApiResponse>(res)
}

export async function createMeme(payload: CreateMemePayload): Promise<MemeApiItem> {
  const res = await fetch(BASE_URL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  })
  return parseResponse<MemeApiItem>(res)
}

export async function fetchMemeComments(id: string, page = 0, size = 20): Promise<MemeCommentPageResponse> {
  const res = await fetch(`${BASE_URL}/${encodeURIComponent(id)}/comments?page=${page}&size=${size}`)
  return parseResponse<MemeCommentPageResponse>(res)
}

export async function postMemeComment(id: string, author: string, text: string): Promise<MemeCommentApiItem> {
  const res = await fetch(`${BASE_URL}/${encodeURIComponent(id)}/comments`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ author, text }),
  })
  return parseResponse<MemeCommentApiItem>(res)
}

export async function reactToMeme(
  id: string,
  payload: { views?: number; likes?: number; reposts?: number },
): Promise<MemeAnalyticsApiResponse> {
  const res = await fetch(`${BASE_URL}/${encodeURIComponent(id)}/reactions`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      views: payload.views ?? 0,
      likes: payload.likes ?? 0,
      reposts: payload.reposts ?? 0,
    }),
  })
  return parseResponse<MemeAnalyticsApiResponse>(res)
}
