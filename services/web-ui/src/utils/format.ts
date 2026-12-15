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

/** plural(3, ['заявка','заявки','заявок']) -> "заявки" */
export function plural(n: number, forms: [string, string, string]): string {
  const a = Math.abs(n) % 100
  const b = a % 10
  if (a > 10 && a < 20) return forms[2]
  if (b > 1 && b < 5) return forms[1]
  if (b === 1) return forms[0]
  return forms[2]
}

export const formatInt = (n: number) => n.toLocaleString('ru-RU').replace(/\u202f/g, '\u00a0')
