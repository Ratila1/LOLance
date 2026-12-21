import { graphqlRequest } from './graphql'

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
  imageBase64?: string
}

export interface FetchMemesParams {
  page?: number
  size?: number
  sort?: string
  tags?: string[]
  signal?: AbortSignal
}

export type NewsType = 'BANNED' | 'TRENDING' | 'MENTIONED'

export interface NewsApiItem {
  newsId: string
  externalMemeId: string | null
  memeId: string | null
  ticker: string | null
  newsType: NewsType
  headline: string
  description: string | null
  publishedAt: string
}

export interface NewsPageResponse {
  content: NewsApiItem[]
  totalElements: number
  totalPages: number
  number: number
  size: number
}

const MEME_FIELDS = `
  id
  ticker
  title
  description
  imageUrl
  contentType
  fileSizeBytes
  source
  sourceChannel
  viralityScore
  trendPhase
  status
  viewsCount
  likesCount
  repostsCount
  commentsCount
  forecastScore
  forecastDirection
  tags
  createdAt
  updatedAt
`

const VIRALITY_FIELDS = `
  id
  viralityScore
  velocity
  syntheticViews
  syntheticReactions
  phase
  recordedAt
`

function toMemePage(raw: {
  content: MemeApiItem[]
  totalElements: number
  totalPages: number
  number: number
  size: number
}): MemePageResponse {
  return {
    ...raw,
    first: raw.number === 0,
    last: raw.totalPages <= 0 || raw.number + 1 >= raw.totalPages,
  }
}

export async function fetchMemes(params: FetchMemesParams = {}): Promise<MemePageResponse> {
  const query = `
    query GetMemes($tags: [String!], $page: Int!, $size: Int!, $sort: String) {
      memes(tags: $tags, page: $page, size: $size, sort: $sort) {
        content {
          ${MEME_FIELDS}
        }
        totalElements
        totalPages
        number
        size
      }
    }
  `
  const data = await graphqlRequest<{
    memes: {
      content: MemeApiItem[]
      totalElements: number
      totalPages: number
      number: number
      size: number
    }
  }>(
    query,
    {
      tags: params.tags && params.tags.length > 0 ? params.tags : null,
      page: params.page ?? 0,
      size: params.size ?? 20,
      sort: params.sort ?? null,
    },
    { signal: params.signal },
  )
  return toMemePage(data.memes)
}

export async function searchMemes(
  params: FetchMemesParams & { q?: string } = {},
): Promise<MemePageResponse> {
  const query = `
    query SearchMemes($q: String, $tags: [String!], $page: Int!, $size: Int!, $sort: String) {
      searchMemes(q: $q, tags: $tags, page: $page, size: $size, sort: $sort) {
        content {
          ${MEME_FIELDS}
        }
        totalElements
        totalPages
        number
        size
      }
    }
  `
  const data = await graphqlRequest<{
    searchMemes: {
      content: MemeApiItem[]
      totalElements: number
      totalPages: number
      number: number
      size: number
    }
  }>(
    query,
    {
      q: params.q ?? null,
      tags: params.tags && params.tags.length > 0 ? params.tags : null,
      page: params.page ?? 0,
      size: params.size ?? 20,
      sort: params.sort ?? null,
    },
    { signal: params.signal },
  )
  return toMemePage(data.searchMemes)
}

export async function fetchMemeDetail(id: string, historyLimit = 20): Promise<MemeDetailApiResponse> {
  const query = `
    query GetMemeDetail($id: ID!, $historyLimit: Int!) {
      memeDetail(id: $id, historyLimit: $historyLimit) {
        meme {
          ${MEME_FIELDS}
        }
        history {
          ${VIRALITY_FIELDS}
        }
      }
    }
  `
  const data = await graphqlRequest<{ memeDetail: MemeDetailApiResponse | null }>(query, {
    id,
    historyLimit,
  })
  if (!data.memeDetail) {
    throw new Error('Мем не найден')
  }
  return data.memeDetail
}

export async function createMeme(payload: CreateMemePayload): Promise<MemeApiItem> {
  const mutation = `
    mutation CreateMeme($input: CreateMemeInput!) {
      createMeme(input: $input) {
        ${MEME_FIELDS}
      }
    }
  `
  const data = await graphqlRequest<{ createMeme: MemeApiItem }>(mutation, {
    input: {
      ticker: payload.ticker,
      title: payload.title,
      description: payload.description ?? null,
      imagePath: payload.imagePath,
      contentType: payload.contentType,
      fileSizeBytes: payload.fileSizeBytes ?? null,
      tags: payload.tags ?? null,
      imageBase64: payload.imageBase64 ?? null,
    },
  })
  return data.createMeme
}

export async function reactToMeme(
  id: string,
  payload: { views?: number; likes?: number; reposts?: number },
): Promise<MemeAnalyticsApiResponse> {
  const mutation = `
    mutation RecordMemeReactions($id: ID!, $input: MemeReactionInput!) {
      recordMemeReactions(id: $id, input: $input) {
        memeId
        ticker
        viewsCount
        likesCount
        repostsCount
        commentsCount
        viralityScore
        trendPhase
        forecastScore
        forecastDirection
        history {
          ${VIRALITY_FIELDS}
        }
      }
    }
  `
  const data = await graphqlRequest<{ recordMemeReactions: MemeAnalyticsApiResponse }>(mutation, {
    id,
    input: {
      views: payload.views ?? 0,
      likes: payload.likes ?? 0,
      reposts: payload.reposts ?? 0,
    },
  })
  return data.recordMemeReactions
}

export async function fetchNews(params: { ticker?: string; page?: number; size?: number; signal?: AbortSignal } = {}): Promise<NewsPageResponse> {
  const query = `
    query GetNews($ticker: String, $page: Int!, $size: Int!) {
      news(ticker: $ticker, page: $page, size: $size) {
        content {
          newsId
          externalMemeId
          memeId
          ticker
          newsType
          headline
          description
          publishedAt
        }
        totalElements
        totalPages
        number
        size
      }
    }
  `
  const data = await graphqlRequest<{ news: NewsPageResponse }>(
    query,
    {
      ticker: params.ticker ?? null,
      page: params.page ?? 0,
      size: params.size ?? 20,
    },
    { signal: params.signal },
  )
  return data.news
}
