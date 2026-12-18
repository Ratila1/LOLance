import type { Meme } from './memes'

export type Range = '1h' | '24h' | '7d' | '30d'
export const RANGES: { id: Range; label: string }[] = [
  { id: '1h', label: '1Ч' },
  { id: '24h', label: '24Ч' },
  { id: '7d', label: '7Д' },
  { id: '30d', label: '30Д' },
]
export const X_LABELS: Record<Range, string[]> = {
  '1h': ['13:30', '13:40', '13:50', '14:00', '14:10', '14:20'],
  '24h': ['00:00', '04:00', '08:00', '12:00', '16:00', '20:00'],
  '7d': ['пн', 'вт', 'ср', 'чт', 'пт', 'сб'],
  '30d': ['1', '6', '11', '16', '21', '26'],
}

function rng(seed: string) {
  let h = 1779033703
  for (let i = 0; i < seed.length; i++) h = Math.imul(h ^ seed.charCodeAt(i), 3432918353)
  let a = h >>> 0
  return () => {
    a = (a + 0x6d2b79f5) >>> 0
    let t = a
    t = Math.imul(t ^ (t >>> 15), t | 1)
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61)
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

/** Детерминированный ДЕМО-ряд цен: последняя точка всегда равна текущей цене мема. */
export function makeSeries(meme: Meme, range: Range, n = 24): number[] {
  const rand = rng(meme.id + range)
  const drift = { '1h': 0.15, '24h': 1, '7d': 1.6, '30d': 2.4 }[range]
  const amp = { '1h': 0.005, '24h': 0.014, '7d': 0.03, '30d': 0.05 }[range]
  const growth = Math.max(Math.abs(meme.change24h) / 100, 0.02) * drift * Math.sign(meme.change24h || 1)
  const start = meme.price / (1 + growth)
  return Array.from({ length: n }, (_, i) => {
    const t = i / (n - 1)
    const noise = (rand() - 0.5) * 2 * amp * meme.price * Math.sin(Math.PI * Math.min(t * 1.1, 1))
    return i === n - 1 ? meme.price : start + (meme.price - start) * t + noise
  })
}

export function axisTicks(values: number[]) {
  const finite = values.filter(Number.isFinite)
  if (finite.length === 0) return { top: 1, bottom: 0, ticks: [1, 1, 0, 0] }

  let top = Math.ceil(Math.max(...finite) / 5) * 5
  let bottom = Math.floor(Math.min(...finite) / 5) * 5
  if (top === bottom) {
    top += 5
    bottom -= 5
  }
  const step = (top - bottom) / 3
  return { top, bottom, ticks: [0, 1, 2, 3].map((i) => Math.round(top - step * i)) }
}

export interface DemoTrade { time: string; side: 'buy' | 'sell'; qty: number; price: number }
export function demoTrades(meme: Meme): DemoTrade[] {
  const rows: [string, 'buy' | 'sell', number, number][] = [
    ['14:32', 'buy', 5, 0], ['14:29', 'sell', 8, -0.5], ['14:26', 'buy', 12, -1.9],
  ]
  return rows.map(([time, side, qty, off]) => ({ time, side, qty, price: Math.round((meme.price + off * (meme.price / 128.4)) * 100) / 100 }))
}
