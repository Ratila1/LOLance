import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchMyOrders } from '@/api/exchange'

afterEach(() => {
  vi.restoreAllMocks()
})

describe('order GraphQL query compatibility', () => {
  it('falls back to the legacy query once when statusReason is not yet in the schema', async () => {
    const queries: string[] = []
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (_input, init) => {
      const body = JSON.parse(String(init?.body ?? '{}')) as { query?: string }
      const query = String(body.query ?? '')
      queries.push(query)
      if (query.includes('statusReason')) {
        return new Response(
          JSON.stringify({
            errors: [
              {
                message: "Validation error (FieldUndefined) : Field 'statusReason' in type 'Order' is undefined",
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        )
      }
      return new Response(
        JSON.stringify({
          data: {
            myOrders: [
              {
                orderId: 'legacy-1', ticker: 'AAA', side: 'BUY', type: 'LIMIT', quantity: 1,
                priceMinor: 100, filledQuantity: 0, avgFillPriceMinor: null, status: 'OPEN',
                createdAt: '2026-12-17T10:00:00Z', updatedAt: '2026-12-17T10:00:00Z',
              },
            ],
          },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      )
    })

    const orders = await fetchMyOrders({ status: 'ALL' })

    expect(orders).toHaveLength(1)
    expect(orders[0].orderId).toBe('legacy-1')
    expect(orders[0].statusReason).toBeUndefined()
    expect(queries).toHaveLength(2)
    expect(queries[0]).toContain('statusReason')
    expect(queries[1]).not.toContain('statusReason')
  })
})
