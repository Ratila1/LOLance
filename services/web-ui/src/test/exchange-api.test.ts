import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchMemesBatch } from '@/api/exchange'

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
