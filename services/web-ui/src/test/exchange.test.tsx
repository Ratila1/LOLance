import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import App from '@/App'
import {
  availableUnits, cancelOrder, initialState, placeOrder, portfolioValue, reservedCash, validateOrder,
} from '@/store/exchangeLogic'

afterEach(() => {
  vi.restoreAllMocks()
  localStorage.removeItem('lolance_demo')
})

beforeEach(() => {
  localStorage.setItem('lolance_demo', '1')
})

describe('exchange logic', () => {
  it('matches design numbers', () => {
    expect(portfolioValue(initialState)).toBe(2858.4)
    expect(reservedCash(initialState)).toBe(804)
    expect(availableUnits(initialState, 'cat')).toBe(5)
  })
  it('executes a market buy', () => {
    const { state, executed } = placeOrder(initialState, { ticker: 'capy', side: 'buy', type: 'market', qty: 5 }, '10.12')
    expect(executed).toBe(true)
    expect(state.cash).toBe(1838)
    expect(state.holdings.capy).toBe(17)
    expect(state.trades[0]).toMatchObject({ date: '10.12', total: 642 })
  })
  it('queues a limit order and releases reserve on cancel', () => {
    const { state } = placeOrder(initialState, { ticker: 'wait', side: 'buy', type: 'limit', qty: 2, limitPrice: 50 }, '10.12')
    expect(state.cash).toBe(2380)
    expect(state.orders).toHaveLength(4)
    expect(cancelOrder(state, state.orders[3].id).cash).toBe(2480)
  })
  it('validates input', () => {
    expect(validateOrder(initialState, { ticker: 'capy', side: 'buy', type: 'market', qty: 0 })).toMatch(/целое/)
    expect(validateOrder(initialState, { ticker: 'capy', side: 'buy', type: 'market', qty: 100 })).toMatch(/Недостаточно средств/)
    expect(validateOrder(initialState, { ticker: 'cat', side: 'sell', type: 'market', qty: 6 })).toMatch(/Недостаточно мемов/)
    expect(validateOrder(initialState, { ticker: 'capy', side: 'buy', type: 'limit', qty: 1 })).toMatch(/лимитную/)
  })
})

const renderAt = async (path: string) => {
  const result = render(<MemoryRouter initialEntries={[path]}><App /></MemoryRouter>)
  await screen.findByRole('heading', { level: 1 })
  return result
}

describe('exchange pages', () => {
  it('shows the marquee ticker with a hidden duplicate group', async () => {
    const { container } = await renderAt('/exchange')
    expect(container.querySelectorAll('.ticker__group')).toHaveLength(2)
    expect(container.querySelector('.ticker__group[aria-hidden="true"]')).toBeTruthy()
  })
  it('market search filters rows', async () => {
    await renderAt('/exchange')
    await userEvent.type(screen.getByPlaceholderText('Поиск мема'), 'кот')
    expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(2)
    expect(screen.getByText('Показано 1–1 из 1 мем · Демо-котировки')).toBeInTheDocument()
  })
  it('trade form executes demo order and updates balance', async () => {
    await renderAt('/exchange/trade')
    expect(screen.getByText('642,00 М', { selector: 'output' })).toBeInTheDocument()
    await userEvent.selectOptions(screen.getByLabelText('Тип заявки'), 'market')
    await userEvent.click(screen.getByRole('button', { name: /Купить CAPY/ }))
    expect(await screen.findByText(/Демо-сделка исполнена/, {}, { timeout: 3000 })).toBeInTheDocument()
    expect(screen.getAllByText('1 838,00 М').length).toBeGreaterThan(0)
  })
  it('trade form shows an error for too many units', async () => {
    await renderAt('/exchange/trade')
    const qty = screen.getByLabelText('Количество')
    await userEvent.clear(qty)
    await userEvent.type(qty, '999')
    await userEvent.click(screen.getByRole('button', { name: /Купить CAPY/ }))
    expect(screen.getByRole('alert')).toHaveTextContent('Недостаточно средств')
  })
  it('orders page cancels an order', async () => {
    await renderAt('/exchange/orders')
    expect(screen.getAllByRole('button', { name: /Отменить/ })).toHaveLength(3)
    await userEvent.click(screen.getByRole('button', { name: /Отменить заявку: CAPY/ }))
    expect(screen.getAllByRole('button', { name: /Отменить/ })).toHaveLength(2)
  })
  it('history page has no fake period filter, wraps its table and labels totals honestly', async () => {
    const { container } = await renderAt('/exchange/history')
    expect(screen.queryByRole('combobox', { name: 'Период' })).not.toBeInTheDocument()
    expect(screen.queryByText('За 7 дней')).not.toBeInTheDocument()
    expect(screen.getByText('Всего сделок')).toBeInTheDocument()
    expect(container.querySelector('.table-scroll table.data-table')).toBeTruthy()
  })
  it('shows the demo top-5 traders leaderboard on the market page', async () => {
    await renderAt('/exchange')
    expect(screen.getByRole('heading', { name: 'Топ трейдеров' })).toBeInTheDocument()
    expect(screen.getByRole('list', { name: 'Топ-5 трейдеров биржи' })).toBeInTheDocument()
    expect(screen.getByText('CapyTrader')).toBeInTheDocument()
    expect(screen.getByText('1,84×')).toBeInTheDocument()
  })

  it('unknown meme shows a picker instead of redirecting', async () => {
    await renderAt('/exchange/meme/nope')
    expect(await screen.findByRole('heading', { level: 1, name: 'Мем не найден' })).toBeInTheDocument()
    expect(screen.getByPlaceholderText('Поиск по названию или тикеру')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /На рынок/ })).toBeInTheDocument()
  })

  it('loads live instruments from BFF when available', async () => {
    localStorage.removeItem('lolance_demo')
    vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              data: {
                instruments: [
                  {
                    ticker: 'PEPE',
                    memeId: 'meme-pepe-1',
                    status: 'TRADING',
                    lastPriceMinor: 15000,
                    totalShares: 1000,
                    listedAt: '2026-12-16T10:00:00Z',
                    meme: {
                      id: 'meme-pepe-1',
                      ticker: 'PEPE',
                      title: 'Лягушонок Пепе',
                      description: 'Классика рынка.',
                      imageUrl: '/images/meme-capybara.webp',
                      contentType: 'image/webp',
                      fileSizeBytes: null,
                      source: 'STARTER',
                      sourceChannel: 'pepe',
                      viralityScore: 70,
                      trendPhase: 'RISING',
                      status: 'ACTIVE',
                      tags: [],
                      createdAt: '2026-12-16T10:00:00Z',
                      updatedAt: '2026-12-16T10:00:00Z',
                    },
                    marketQuote: {
                      ticker: 'PEPE',
                      lastPriceMinor: 15000,
                      change1mPct: 0,
                      change15mPct: 0,
                      change24hPct: 0,
                      volume15m: 0,
                      fairPriceMinor: null,
                      fairChange1mPct: null,
                      fairChange15mPct: null,
                      fairChange24hPct: null,
                      hasTrades: true,
                      initialPriceMinor: 15000,
                    },
                  },
                ],
              },
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } },
          ),
        )
      }
      if (q.includes('GetMemesBatch')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              data: {
                memesBatch: [
                  {
                    id: 'meme-pepe-1',
                    ticker: 'PEPE',
                    title: 'Лягушонок Пепе',
                    description: 'Классика рынка.',
                    imageUrl: '/images/meme-capybara.webp',
                    contentType: 'image/webp',
                    fileSizeBytes: null,
                    source: 'STARTER',
                    sourceChannel: 'pepe',
                    viralityScore: 70,
                    trendPhase: 'RISING',
                    status: 'ACTIVE',
                    tags: [],
                    createdAt: '2026-12-16T10:00:00Z',
                    updatedAt: '2026-12-16T10:00:00Z',
                  },
                ],
              },
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } },
          ),
        )
      }
      return Promise.resolve(new Response(JSON.stringify({ data: {} }), { status: 200 }))
    })

    await renderAt('/exchange')
    expect(await screen.findByText('Лягушонок Пепе')).toBeInTheDocument()
    expect(screen.getByText('150,00 М')).toBeInTheDocument()
    expect(screen.getByText('Биржа', { selector: '.stat-tile__value' })).toBeInTheDocument()
  })
})
