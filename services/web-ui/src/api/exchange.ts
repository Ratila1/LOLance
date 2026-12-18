import { graphqlRequest } from './graphql'
import type { MemeApiItem } from './memes'

export type InstrumentStatus = 'TRADING' | 'DELISTED'
export type BffOrderSide = 'BUY' | 'SELL'
export type BffOrderType = 'MARKET' | 'LIMIT'
export type BffOrderStatus = 'OPEN' | 'PARTIALLY_FILLED' | 'FILLED' | 'CANCELLED' | 'REJECTED'
export type OrderFilterStatus = 'OPEN' | 'FILLED' | 'CANCELLED' | 'ALL'
export type TradeKind = 'MATCH' | 'DELISTING_SETTLEMENT'

export interface InstrumentDto {
  ticker: string
  memeId: string
  status: InstrumentStatus
  lastPriceMinor: number
  totalShares: number
  listedAt: string
}

export interface InstrumentPageDto {
  items: InstrumentDto[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export interface BookLevelDto {
  priceMinor: number
  quantity: number
}

export interface OrderBookDto {
  ticker: string
  lastPriceMinor: number | null
  bids: BookLevelDto[]
  asks: BookLevelDto[]
  asOf: string
}

export interface TradeDto {
  tradeId: string
  ticker: string
  sequence: number
  priceMinor: number
  quantity: number
  buyerId: string
  sellerId: string
  kind: TradeKind
  executedAt: string
}

export interface OrderDto {
  orderId: string
  ticker: string
  side: BffOrderSide
  type: BffOrderType
  quantity: number
  priceMinor: number | null
  filledQuantity: number
  avgFillPriceMinor: number | null
  status: BffOrderStatus
  statusReason?: string | null
  createdAt: string
  updatedAt: string
}

export interface PositionDto {
  ticker: string
  quantity: number
  reservedQuantity: number
  avgPriceMinor: number
}

export interface PortfolioDto {
  playerId: string
  displayName: string
  balanceMinor: number
  reservedMinor: number
  positions: PositionDto[]
}

export interface PlaceOrderBffInput {
  ticker: string
  side: BffOrderSide
  type: BffOrderType
  quantity: number
  priceMinor?: number | null
  idempotencyKey?: string
}

const ORDER_FIELDS_BASE = `
  orderId
  ticker
  side
  type
  quantity
  priceMinor
  filledQuantity
  avgFillPriceMinor
  status
  createdAt
  updatedAt
`
const ORDER_FIELDS = `${ORDER_FIELDS_BASE}
  statusReason
`

// WP-1 (statusReason) может быть ещё не задеплоен на стенде. Фронтенд умеет
// работать с nullable-полем и один раз откатывается на legacy-запрос без него.
let orderStatusReasonSupported = true

function isMissingStatusReasonError(error: unknown): boolean {
  return error instanceof Error && /statusReason/i.test(error.message)
}

async function requestOrder<T>(
  buildQuery: (fields: string) => string,
  variables: Record<string, unknown>,
  options: { token?: string | null; signal?: AbortSignal } = {},
): Promise<T> {
  const request = (fields: string) => graphqlRequest<T>(buildQuery(fields), variables, options)
  if (orderStatusReasonSupported) {
    try {
      return await request(ORDER_FIELDS)
    } catch (error) {
      if (!isMissingStatusReasonError(error)) throw error
      orderStatusReasonSupported = false
    }
  }
  return request(ORDER_FIELDS_BASE)
}

export async function fetchInstruments(signal?: AbortSignal): Promise<InstrumentDto[]> {
  const query = `
    query GetInstruments {
      instruments {
        ticker
        memeId
        status
        lastPriceMinor
        totalShares
        listedAt
      }
    }
  `
  const data = await graphqlRequest<{ instruments: InstrumentDto[] }>(query, undefined, { signal })
  return data.instruments
}

export async function fetchMarketPage(page: number, size: number, signal?: AbortSignal): Promise<InstrumentPageDto> {
  const query = `
    query GetMarketPage($page: Int!, $size: Int!) {
      instrumentsPage(page: $page, size: $size) {
        page
        size
        totalElements
        totalPages
        items {
          ticker
          memeId
          status
          lastPriceMinor
          totalShares
          listedAt
        }
      }
    }
  `
  const data = await graphqlRequest<{ instrumentsPage: InstrumentPageDto }>(query, { page, size }, { signal })
  return data.instrumentsPage
}

export async function fetchMemesBatch(tickers: string[], signal?: AbortSignal): Promise<MemeApiItem[]> {
  if (tickers.length === 0) return []
  const query = `
    query GetMemesBatch($tickers: [String!]) {
      memesBatch(tickers: $tickers) {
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
      }
    }
  `
  const memes: MemeApiItem[] = []
  const uniqueTickers = [...new Set(tickers)]
  const batchSize = 100
  for (let offset = 0; offset < uniqueTickers.length; offset += batchSize) {
    signal?.throwIfAborted()
    const batch = uniqueTickers.slice(offset, offset + batchSize)
    try {
      const data = await graphqlRequest<{ memesBatch: MemeApiItem[] }>(query, { tickers: batch }, { signal })
      memes.push(...data.memesBatch)
    } catch (error) {
      if (signal?.aborted) throw error
      // Exchange instruments can still be shown while one catalog batch is unavailable.
    }
  }
  return memes
}

export async function fetchOrderBook(ticker: string, depth = 10, signal?: AbortSignal): Promise<OrderBookDto> {
  const query = `
    query GetOrderBook($ticker: String!, $depth: Int!) {
      orderBook(ticker: $ticker, depth: $depth) {
        ticker
        lastPriceMinor
        bids {
          priceMinor
          quantity
        }
        asks {
          priceMinor
          quantity
        }
        asOf
      }
    }
  `
  const data = await graphqlRequest<{ orderBook: OrderBookDto }>(query, { ticker, depth }, { signal })
  return data.orderBook
}

export async function fetchTrades(
  params: { ticker?: string; mine?: boolean; page?: number; size?: number; signal?: AbortSignal } = {},
): Promise<TradeDto[]> {
  const query = `
    query GetTrades($ticker: String, $mine: Boolean!, $page: Int!, $size: Int!) {
      trades(ticker: $ticker, mine: $mine, page: $page, size: $size) {
        tradeId
        ticker
        sequence
        priceMinor
        quantity
        buyerId
        sellerId
        kind
        executedAt
      }
    }
  `
  const data = await graphqlRequest<{ trades: TradeDto[] }>(
    query,
    {
      ticker: params.ticker ?? null,
      mine: params.mine ?? false,
      page: params.page ?? 0,
      size: params.size ?? 20,
    },
    { signal: params.signal },
  )
  return data.trades
}

export async function fetchMyOrders(
  params: { status?: OrderFilterStatus; ticker?: string; page?: number; size?: number; signal?: AbortSignal } = {},
): Promise<OrderDto[]> {
  const data = await requestOrder<{ myOrders: OrderDto[] }>(
    (fields) => `
      query GetMyOrders($status: OrderFilterStatus, $ticker: String, $page: Int!, $size: Int!) {
        myOrders(status: $status, ticker: $ticker, page: $page, size: $size) {
          ${fields}
        }
      }
    `,
    {
      status: params.status ?? 'OPEN',
      ticker: params.ticker ?? null,
      page: params.page ?? 0,
      size: params.size ?? 50,
    },
    { signal: params.signal },
  )
  return data.myOrders
}

export async function fetchPortfolio(signal?: AbortSignal): Promise<PortfolioDto> {
  const query = `
    query GetPortfolio {
      portfolio {
        playerId
        displayName
        balanceMinor
        reservedMinor
        positions {
          ticker
          quantity
          reservedQuantity
          avgPriceMinor
        }
      }
    }
  `
  const data = await graphqlRequest<{ portfolio: PortfolioDto }>(query, undefined, { signal })
  return data.portfolio
}

export async function placeOrderBff(input: PlaceOrderBffInput): Promise<OrderDto> {
  const idempotencyKey =
    input.idempotencyKey && input.idempotencyKey.trim().length > 0
      ? input.idempotencyKey.trim()
      : typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
        ? crypto.randomUUID()
        : `web-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
  const data = await requestOrder<{ placeOrder: OrderDto }>(
    (fields) => `
      mutation PlaceOrder($input: PlaceOrderInput!) {
        placeOrder(input: $input) {
          ${fields}
        }
      }
    `,
    {
      input: {
        ticker: input.ticker,
        side: input.side,
        type: input.type,
        quantity: input.quantity,
        priceMinor: input.priceMinor ?? null,
        idempotencyKey,
      },
    },
  )
  return data.placeOrder
}

export async function cancelOrderBff(orderId: string): Promise<OrderDto> {
  const data = await requestOrder<{ cancelOrder: OrderDto }>(
    (fields) => `
      mutation CancelOrder($orderId: ID!) {
        cancelOrder(orderId: $orderId) {
          ${fields}
        }
      }
    `,
    { orderId },
  )
  return data.cancelOrder
}
