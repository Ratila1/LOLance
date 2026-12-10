const NBSP = '\u00a0'
const MINUS = '\u2212'

/** 128.4 -> "128,40 М" (М — виртуальная валюта) */
export function formatPrice(value: number): string {
  const body = value.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
  return `${body.replace(/\u202f/g, NBSP)}${NBSP}М`
}

/** 12.4 -> "+12,4%", -2.1 -> "−2,1%" */
export function formatChange(value: number): string {
  const sign = value > 0 ? '+' : value < 0 ? MINUS : ''
  const body = Math.abs(value).toLocaleString('ru-RU', { minimumFractionDigits: 1, maximumFractionDigits: 1 })
  return `${sign}${body}%`
}

export function changeDirection(value: number): 'up' | 'down' | 'flat' {
  return value > 0 ? 'up' : value < 0 ? 'down' : 'flat'
}
