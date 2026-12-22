import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchMemesBatch } from '@/api/exchange'
import { GraphQLError, graphqlRequest } from '@/api/graphql'

describe('exchange catalog requests', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('keeps successful batches when one catalog request fails', async () => {
    const tickers = Array.from({ length: 201 }, (_, index) => `PIN-${index}`)
    const batches: string[][] = []
    const fetchBatch = vi.fn(async (_url: string, init: RequestInit) => {
      const body = JSON.parse(String(init.body)) as { variables: { tickers: string[] } }
      const batch = body.variables.tickers
      batches.push(batch)
      if (batch.includes('PIN-100')) return Response.json({}, { status: 503 })
      return Response.json({ data: { memesBatch: batch.map((ticker) => ({ ticker })) } })
    })
    vi.stubGlobal('fetch', fetchBatch)

    const result = await fetchMemesBatch([...tickers, tickers[0]])

    expect(batches.map((batch) => batch.length)).toEqual([100, 100, 1])
    expect(result.map((meme) => meme.ticker)).toEqual([...tickers.slice(0, 100), 'PIN-200'])
  })
})

describe('graphql BFF error mapping', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('maps GraphQL error extensions status, message and traceId', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        Response.json({
          errors: [
            {
              message: 'Upstream unavailable',
              extensions: { code: 'SERVICE_UNAVAILABLE', httpStatus: 503, traceId: 'trace-1' },
            },
          ],
        }),
      ),
    )

    await expect(graphqlRequest('query { test }')).rejects.toMatchObject({
      name: 'GraphQLError',
      message: 'Upstream unavailable',
      status: 503,
      code: 'SERVICE_UNAVAILABLE',
      traceId: 'trace-1',
    })
  })

  it('falls back to extensions detail/title when message is empty', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        Response.json({
          errors: [
            {
              message: '',
              extensions: { status: 400, detail: 'Ticker is invalid', title: 'Bad Request', traceId: 'trace-2' },
            },
          ],
        }),
      ),
    )

    try {
      await graphqlRequest('query { test }')
      expect.unreachable('should throw')
    } catch (error) {
      expect(error).toBeInstanceOf(GraphQLError)
      expect(error).toMatchObject({
        message: 'Ticker is invalid',
        status: 400,
        traceId: 'trace-2',
      })
    }
  })

  it('maps non-JSON HTTP error body status', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('gateway timeout', { status: 504 })))

    await expect(graphqlRequest('query { test }')).rejects.toMatchObject({
      message: 'Ошибка запроса (504)',
      status: 504,
    })
  })
})
