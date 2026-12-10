import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react'
import { getMeme } from '@/data/memes'
import { formatPrice } from '@/utils/format'
import {
  cancelOrder, initialState, placeOrder, validateOrder,
  type ExchangeState, type OrderInput,
} from './exchangeLogic'

export interface PlaceResult { ok: boolean; message: string }
interface Ctx { state: ExchangeState; place: (i: OrderInput) => PlaceResult; cancel: (id: string) => void }

const ExchangeCtx = createContext<Ctx | null>(null)

const today = () => {
  const d = new Date()
  return `${String(d.getDate()).padStart(2, '0')}.${String(d.getMonth() + 1).padStart(2, '0')}`
}

/** Учебное состояние биржи: хранится только в памяти вкладки, бэкенда нет. */
export function ExchangeProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<ExchangeState>(initialState)

  const place = useCallback((input: OrderInput): PlaceResult => {
    const error = validateOrder(state, input)
    if (error) return { ok: false, message: error }
    const { state: next, executed } = placeOrder(state, input, today())
    setState(next)
    const t = getMeme(input.ticker)!.ticker
    const sum = formatPrice(next.trades[0]?.total ?? 0)
    const verb = input.side === 'buy' ? 'куплено' : 'продано'
    return {
      ok: true,
      message: executed
        ? `Демо-сделка исполнена: ${verb} ${input.qty} ${t} на ${sum}. Деньги виртуальные.`
        : `Демо-заявка размещена: ${input.side === 'buy' ? 'покупка' : 'продажа'} ${input.qty} ${t} по ${formatPrice(input.limitPrice ?? 0)}. Она ждёт в разделе «Заявки».`,
    }
  }, [state])

  const cancel = useCallback((id: string) => setState((s) => cancelOrder(s, id)), [])
  const value = useMemo(() => ({ state, place, cancel }), [state, place, cancel])
  return <ExchangeCtx.Provider value={value}>{children}</ExchangeCtx.Provider>
}

export function useExchange(): Ctx {
  const c = useContext(ExchangeCtx)
  if (!c) throw new Error('useExchange must be used inside ExchangeProvider')
  return c
}
