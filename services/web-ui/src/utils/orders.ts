export const ORDER_STATUS_LABELS: Record<string, string> = {
  OPEN: 'Открыта',
  PARTIALLY_FILLED: 'Частично исполнена',
  FILLED: 'Исполнена',
  CANCELLED: 'Отменена',
  REJECTED: 'Отклонена',
}

export function orderStatusLabel(status: string): string {
  return ORDER_STATUS_LABELS[status] ?? status
}

const STATUS_REASON_LABELS: Record<string, string> = {
  MARKET_NO_LIQUIDITY: 'Нет встречных заявок — рыночная заявка не может исполниться.',
  MARKET_REMAINDER: 'Рыночная заявка исполнена частично — остаток отменён.',
  USER_CANCEL: 'Заявка отменена пользователем.',
  INSTRUMENT_DELISTED: 'Торги инструментом остановлены.',
  INSUFFICIENT_FUNDS: 'Недостаточно свободных средств.',
  INSUFFICIENT_SHARES: 'Недостаточно доступных мемов.',
}

export function orderStatusReasonLabel(reason?: string | null): string | null {
  if (!reason || !reason.trim()) return null
  const code = reason.trim()
  return STATUS_REASON_LABELS[code] ?? `Причина: ${code}`
}
