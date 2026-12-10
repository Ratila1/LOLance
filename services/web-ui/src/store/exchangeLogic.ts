import { MEMES, getMeme, type MemeId } from '@/data/memes'
import { formatInt, formatPrice } from '@/utils/format'

export type Side = 'buy' | 'sell'
export type OrderType = 'market' | 'limit'
export interface Order { id: string; ticker: MemeId; side: Side; qty: number; price: number }
export interface Trade { id: string; date: string; ticker: MemeId; side: Side; qty: number; total: number }
export interface ExchangeState {
  cash: number // свободные средства (без учёта резерва под лимитные заявки)
  holdings: Record<MemeId, number>
  orders: Order[]
  trades: Trade[]
  seq: number
}
export interface OrderInput { ticker: MemeId; side: Side; type: OrderType; qty: number; limitPrice?: number }

const r2 = (n: number) => Math.round(n * 100) / 100

export const initialState: ExchangeState = {
  cash: 2480,
  holdings: { capy: 12, cat: 8, wait: 10, fsc: 0 },
  orders: [
    { id: 'o1', ticker: 'capy', side: 'buy', qty: 5, price: 120 },
    { id: 'o2', ticker: 'cat', side: 'sell', qty: 3, price: 105 },
    { id: 'o3', ticker: 'wait', side: 'buy', qty: 4, price: 51 },
  ],
  trades: [
    { id: 't4', date: '18.05', ticker: 'capy', side: 'buy', qty: 5, total: 642 },
    { id: 't3', date: '17.05', ticker: 'cat', side: 'sell', qty: 2, total: 192.4 },
    { id: 't2', date: '16.05', ticker: 'wait', side: 'buy', qty: 10, total: 548 },
    { id: 't1', date: '15.05', ticker: 'capy', side: 'buy', qty: 7, total: 840 },
  ],
  seq: 10,
}

export const reservedCash = (s: ExchangeState) => r2(s.orders.filter((o) => o.side === 'buy').reduce((a, o) => a + o.qty * o.price, 0))
export const reservedUnits = (s: ExchangeState, t: MemeId) => s.orders.filter((o) => o.side === 'sell' && o.ticker === t).reduce((a, o) => a + o.qty, 0)
export const availableUnits = (s: ExchangeState, t: MemeId) => s.holdings[t] - reservedUnits(s, t)
export const portfolioValue = (s: ExchangeState) => r2(MEMES.reduce((a, m) => a + s.holdings[m.id] * m.price, 0))
export const heldMemes = (s: ExchangeState) => MEMES.filter((m) => s.holdings[m.id] > 0)

export function orderPrice(input: OrderInput): number {
  const meme = getMeme(input.ticker)
  return input.type === 'limit' ? input.limitPrice ?? 0 : meme?.price ?? 0
}
export const estimate = (input: OrderInput) => r2((Number.isFinite(input.qty) ? input.qty : 0) * orderPrice(input))

/** Возвращает текст ошибки или null, если заявку можно разместить. */
export function validateOrder(s: ExchangeState, input: OrderInput): string | null {
  if (!Number.isInteger(input.qty) || input.qty < 1) return 'Введите целое количество от 1.'
  if (input.type === 'limit' && !(input.limitPrice && input.limitPrice > 0)) return 'Укажите лимитную цену больше нуля.'
  if (input.side === 'buy' && estimate(input) > s.cash) return `Недостаточно средств: доступно ${formatPrice(s.cash)}.`
  if (input.side === 'sell' && input.qty > availableUnits(s, input.ticker)) {
    return `Недостаточно мемов для продажи: доступно ${formatInt(availableUnits(s, input.ticker))}.`
  }
  return null
}

export function placeOrder(s: ExchangeState, input: OrderInput, date: string): { state: ExchangeState; executed: boolean } {
  const price = orderPrice(input)
  const total = estimate(input)
  const id = String(s.seq)
  if (input.type === 'market') {
    const sign = input.side === 'buy' ? 1 : -1
    return {
      executed: true,
      state: {
        ...s,
        seq: s.seq + 1,
        cash: r2(s.cash - sign * total),
        holdings: { ...s.holdings, [input.ticker]: s.holdings[input.ticker] + sign * input.qty },
        trades: [{ id: `t${id}`, date, ticker: input.ticker, side: input.side, qty: input.qty, total }, ...s.trades],
      },
    }
  }
  return {
    executed: false,
    state: {
      ...s,
      seq: s.seq + 1,
      cash: input.side === 'buy' ? r2(s.cash - total) : s.cash,
      orders: [...s.orders, { id: `o${id}`, ticker: input.ticker, side: input.side, qty: input.qty, price }],
    },
  }
}

export function cancelOrder(s: ExchangeState, id: string): ExchangeState {
  const o = s.orders.find((x) => x.id === id)
  if (!o) return s
  return { ...s, orders: s.orders.filter((x) => x.id !== id), cash: o.side === 'buy' ? r2(s.cash + o.qty * o.price) : s.cash }
}
