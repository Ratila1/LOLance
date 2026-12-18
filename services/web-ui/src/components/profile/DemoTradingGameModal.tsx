import {
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
  type WheelEvent,
} from 'react'
import { createPortal } from 'react-dom'
import { fetchCandlesCached } from '@/api/marketData'
import { CloseIcon } from '@/components/ui/icons'
import { MEMES } from '@/data/memes'
import { useExchange } from '@/store/ExchangeContext'
import { formatInt, formatPrice } from '@/utils/format'

const INITIAL_DEMO_BALANCE = 10_000
const STORAGE_PREFIX = 'lolance_demo_game_v1'
const CANDLE_COUNT = 36
const TICKS_PER_CANDLE = 5

const DURATION_OPTIONS = [
  { seconds: 5, label: '5с', multiplier: 1.4 },
  { seconds: 15, label: '15с', multiplier: 1.8 },
  { seconds: 30, label: '30с', multiplier: 2.3 },
  { seconds: 60, label: '60с', multiplier: 3.0 },
] as const

const STAKE_PRESETS = [100, 250, 500, 1000] as const

type Direction = 'up' | 'down'

interface SimCandle {
  openTime: number
  open: number
  high: number
  low: number
  close: number
  volume: number
}

interface DemoRoundHistory {
  id: string
  ticker: string
  direction: Direction
  stake: number
  multiplier: number
  durationSec: number
  startPrice: number
  endPrice: number
  won: boolean
  payout: number
  finishedAt: string
}

interface DemoGameStorage {
  balance: number
  history: DemoRoundHistory[]
}

interface ActiveRound {
  ticker: string
  direction: Direction
  stake: number
  multiplier: number
  durationSec: number
  remainingSec: number
  startPrice: number
}

function storageKey(playerId: string | undefined): string {
  return `${STORAGE_PREFIX}:${playerId || 'guest'}`
}

function loadDemoGameState(playerId: string | undefined): DemoGameStorage {
  try {
    const raw = localStorage.getItem(storageKey(playerId))
    if (!raw) return { balance: INITIAL_DEMO_BALANCE, history: [] }
    const parsed = JSON.parse(raw) as Partial<DemoGameStorage>
    const balance = typeof parsed.balance === 'number' && Number.isFinite(parsed.balance) && parsed.balance >= 0
      ? parsed.balance
      : INITIAL_DEMO_BALANCE
    const history = Array.isArray(parsed.history) ? parsed.history.slice(0, 30) : []
    return { balance, history }
  } catch {
    return { balance: INITIAL_DEMO_BALANCE, history: [] }
  }
}

function saveDemoGameState(playerId: string | undefined, state: DemoGameStorage): void {
  try {
    localStorage.setItem(storageKey(playerId), JSON.stringify({
      balance: state.balance,
      history: state.history.slice(0, 30),
    }))
  } catch {
    // ignore storage errors
  }
}

function seedCandles(basePrice: number): SimCandle[] {
  const safeBase = basePrice > 0 ? basePrice : 10
  const now = Date.now()
  const result: SimCandle[] = []
  let price = safeBase * 0.985
  const stepAmp = Math.max(safeBase * 0.008, 0.04)

  for (let i = 0; i < CANDLE_COUNT; i++) {
    const open = Number(price.toFixed(2))
    const drift = (i / CANDLE_COUNT - 0.35) * stepAmp * 0.4 + (Math.random() - 0.48) * stepAmp * 1.4
    const close = i === CANDLE_COUNT - 1
      ? Number(safeBase.toFixed(2))
      : Math.max(0.05, Number((open + drift).toFixed(2)))
    const wickUp = Math.random() * stepAmp * 0.7
    const wickDown = Math.random() * stepAmp * 0.7
    const high = Number((Math.max(open, close) + wickUp).toFixed(2))
    const low = Math.max(0.05, Number((Math.min(open, close) - wickDown).toFixed(2)))
    const volume = Math.round(40 + Math.random() * 260)
    result.push({
      openTime: now - (CANDLE_COUNT - 1 - i) * TICKS_PER_CANDLE * 1000,
      open,
      high,
      low,
      close,
      volume,
    })
    price = close
  }
  return result
}

function computeSma(candles: SimCandle[], period: number): number[] {
  const out: number[] = []
  let sum = 0
  for (let i = 0; i < candles.length; i++) {
    sum += candles[i].close
    if (i >= period) sum -= candles[i - period].close
    out.push(sum / Math.min(i + 1, period))
  }
  return out
}

function buildLinePath(values: number[], width: number, toY: (v: number) => number): string {
  if (values.length < 2) return ''
  const slot = width / values.length
  return values
    .map((v, i) => `${i === 0 ? 'M' : 'L'}${(i * slot + slot / 2).toFixed(2)},${toY(v).toFixed(2)}`)
    .join(' ')
}

function formatAxisNum(val: number, step: number): string {
  const absStep = Math.abs(step)
  const dec = absStep < 0.02 ? 3 : absStep < 0.5 ? 2 : absStep < 5 ? 1 : 0
  return val.toFixed(dec).replace('.', ',')
}

export function DemoTradingGameModal({ playerId, onClose }: { playerId: string | undefined; onClose: () => void }) {
  const { instruments, isLive } = useExchange()
  const clipId = useId()

  const assets = useMemo(() => {
    if (instruments.length > 0) {
      return instruments.map((m) => ({ ticker: m.ticker, name: m.name, price: m.price }))
    }
    return MEMES.map((m) => ({ ticker: m.ticker, name: m.name, price: m.price }))
  }, [instruments])

  const [gameState, setGameState] = useState<DemoGameStorage>(() => loadDemoGameState(playerId))
  const [selectedTicker, setSelectedTicker] = useState<string>(() => assets[0]?.ticker ?? 'PEPE')
  const [stake, setStake] = useState<number>(250)
  const [durationSec, setDurationSec] = useState<number>(DURATION_OPTIONS[1].seconds)
  const [activeRound, setActiveRound] = useState<ActiveRound | null>(null)
  const [lastOutcome, setLastOutcome] = useState<DemoRoundHistory | null>(null)
  const [formError, setFormError] = useState<string | null>(null)
  const [rightTab, setRightTab] = useState<'book' | 'history'>('book')
  const [priceScale, setPriceScale] = useState<number>(1)

  const selectedAsset = assets.find((a) => a.ticker === selectedTicker) ?? assets[0]
  const [candles, setCandles] = useState<SimCandle[]>(() => seedCandles(selectedAsset?.price ?? 10))
  const tickInBarRef = useRef(0)
  const assetsRef = useRef(assets)
  assetsRef.current = assets
  const candlesRef = useRef(candles)
  candlesRef.current = candles

  useEffect(() => {
    if (!selectedAsset) return
    tickInBarRef.current = 0
    setPriceScale(1)
    setCandles(seedCandles(selectedAsset.price))
    if (!isLive) return
    let active = true
    fetchCandlesCached(selectedAsset.ticker, '1m', 36)
      .then((res) => {
        if (!active || !Array.isArray(res) || res.length < 4) return
        const mapped = res.slice(-CANDLE_COUNT).map((c) => ({
          openTime: Date.parse(c.openTime) || Date.now(),
          open: c.open / 100,
          high: c.high / 100,
          low: c.low / 100,
          close: c.close / 100,
          volume: c.volume,
        }))
        setCandles(mapped)
      })
      .catch(() => {
        // fallback to seeded candles
      })
    return () => {
      active = false
    }
  }, [selectedAsset?.ticker, isLive])

  useEffect(() => {
    const timer = window.setInterval(() => {
      setCandles((prev) => {
        if (prev.length === 0) return prev
        const last = prev[prev.length - 1]
        const liveAsset = assetsRef.current.find((a) => a.ticker === selectedTicker)
        const baseStep = Math.max(last.close * 0.0055, 0.03)
        const noise = (Math.random() - 0.492) * baseStep * 1.9
        const livePull = liveAsset && liveAsset.price > 0
          ? (liveAsset.price - last.close) * 0.15
          : 0
        const nextPrice = Math.max(0.05, Number((last.close + noise + livePull).toFixed(2)))
        const volDelta = Math.round(6 + Math.random() * 28)

        tickInBarRef.current += 1
        if (tickInBarRef.current >= TICKS_PER_CANDLE) {
          tickInBarRef.current = 0
          const nextCandle: SimCandle = {
            openTime: Date.now(),
            open: last.close,
            high: Math.max(last.close, nextPrice),
            low: Math.min(last.close, nextPrice),
            close: nextPrice,
            volume: volDelta,
          }
          return [...prev.slice(-(CANDLE_COUNT - 1)), nextCandle]
        }

        const updatedLast: SimCandle = {
          ...last,
          close: nextPrice,
          high: Math.max(last.high, nextPrice),
          low: Math.min(last.low, nextPrice),
          volume: last.volume + volDelta,
        }
        return [...prev.slice(0, -1), updatedLast]
      })

      setActiveRound((round) => {
        if (!round) return null
        const nextRemaining = round.remainingSec - 1
        if (nextRemaining > 0) {
          return { ...round, remainingSec: nextRemaining }
        }
        const latestCandles = candlesRef.current
        const finalPrice = latestCandles[latestCandles.length - 1]?.close ?? round.startPrice
        const won = round.direction === 'up'
          ? finalPrice > round.startPrice
          : finalPrice < round.startPrice
        const payout = won ? Math.round(round.stake * round.multiplier) : 0
        const record: DemoRoundHistory = {
          id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
          ticker: round.ticker,
          direction: round.direction,
          stake: round.stake,
          multiplier: round.multiplier,
          durationSec: round.durationSec,
          startPrice: round.startPrice,
          endPrice: finalPrice,
          won,
          payout,
          finishedAt: new Date().toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit', second: '2-digit' }),
        }
        setGameState((gs) => ({
          balance: gs.balance + payout,
          history: [record, ...gs.history].slice(0, 30),
        }))
        setLastOutcome(record)
        setRightTab('history')
        return null
      })
    }, 1000)

    return () => window.clearInterval(timer)
  }, [selectedTicker])

  useEffect(() => {
    saveDemoGameState(playerId, gameState)
  }, [playerId, gameState])

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !activeRound) onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [onClose, activeRound])

  const currentCandle = candles[candles.length - 1]
  const firstCandle = candles[0]
  const currentPrice = currentCandle?.close ?? selectedAsset?.price ?? 10
  const sessionHigh = Math.max(...candles.map((c) => c.high), currentPrice)
  const sessionLow = Math.min(...candles.map((c) => c.low), currentPrice)
  const sessionVol = candles.reduce((s, c) => s + c.volume, 0)
  const changePct = firstCandle && firstCandle.open > 0
    ? ((currentPrice / firstCandle.open - 1) * 100)
    : 0
  const upNow = changePct >= 0

  const selectedDuration = DURATION_OPTIONS.find((d) => d.seconds === durationSec) ?? DURATION_OPTIONS[1]

  const W = 540
  const H = 260
  const padTop = 10
  const padBottom = 46
  const priceH = H - padTop - padBottom

  const allValues = [
    ...candles.flatMap((c) => [c.low, c.high]),
    ...(activeRound ? [activeRound.startPrice] : []),
  ]
  const rawMin = Math.min(...allValues)
  const rawMax = Math.max(...allValues)
  const mid = (rawMin + rawMax) / 2
  const baseHalf = rawMax > rawMin ? (rawMax - rawMin) / 2 : Math.max(mid * 0.015, 0.08)
  const scaledHalf = baseHalf * 1.18 * priceScale
  const bottom = Math.max(0, mid - scaledHalf)
  const top = Math.max(bottom + 0.02, mid + scaledHalf)
  const yStep = (top - bottom) / 4
  const yTicks = Array.from({ length: 5 }, (_, i) => top - yStep * i)

  const priceToY = (p: number) => padTop + (1 - (p - bottom) / Math.max(top - bottom, 1e-6)) * priceH
  const maxVol = Math.max(1, ...candles.map((c) => c.volume))
  const ma7 = useMemo(() => computeSma(candles, 7), [candles])
  const ma25 = useMemo(() => computeSma(candles, 25), [candles])
  const ma7Path = buildLinePath(ma7, W, priceToY)
  const ma25Path = buildLinePath(ma25, W, priceToY)

  const spotY = Math.max(padTop, Math.min(padTop + priceH, priceToY(currentPrice)))
  const entryY = activeRound
    ? Math.max(padTop, Math.min(padTop + priceH, priceToY(activeRound.startPrice)))
    : null

  const orderBookLevels = useMemo(() => {
    const spread = Math.max(Number((currentPrice * 0.002).toFixed(2)), 0.02)
    const asks = Array.from({ length: 6 }, (_, i) => {
      const lvl = i + 1
      const price = Number((currentPrice + spread * lvl).toFixed(2))
      const qty = Math.round(35 + ((lvl * 73 + Math.round(currentPrice * 100)) % 180))
      return { price, qty, pct: Math.min(100, Math.round((qty / 220) * 100)) }
    })
    const bids = Array.from({ length: 6 }, (_, i) => {
      const lvl = i + 1
      const price = Math.max(0.01, Number((currentPrice - spread * lvl).toFixed(2)))
      const qty = Math.round(35 + ((lvl * 61 + Math.round(currentPrice * 100)) % 180))
      return { price, qty, pct: Math.min(100, Math.round((qty / 220) * 100)) }
    })
    return { asks, bids }
  }, [currentPrice])

  function startRound(direction: Direction) {
    if (activeRound || !selectedAsset) return
    setFormError(null)
    if (!Number.isFinite(stake) || stake <= 0) {
      setFormError('Укажите корректную ставку.')
      return
    }
    if (stake > gameState.balance) {
      setFormError('Недостаточно средств на демо счёте.')
      return
    }
    setLastOutcome(null)
    setGameState((gs) => ({ ...gs, balance: gs.balance - stake }))
    setActiveRound({
      ticker: selectedAsset.ticker,
      direction,
      stake,
      multiplier: selectedDuration.multiplier,
      durationSec: selectedDuration.seconds,
      remainingSec: selectedDuration.seconds,
      startPrice: currentPrice,
    })
  }

  function handleYDrag(e: ReactPointerEvent<HTMLDivElement>) {
    e.preventDefault()
    const startY = e.clientY
    const startScale = priceScale
    const onMove = (me: PointerEvent) => {
      const next = startScale * Math.exp((me.clientY - startY) * 0.008)
      setPriceScale(Math.max(0.15, Math.min(6, Number(next.toFixed(3)))))
    }
    const onUp = () => {
      window.removeEventListener('pointermove', onMove)
      window.removeEventListener('pointerup', onUp)
    }
    window.addEventListener('pointermove', onMove)
    window.addEventListener('pointerup', onUp)
  }

  function handleYWheel(e: WheelEvent<HTMLDivElement>) {
    e.preventDefault()
    const next = priceScale * (e.deltaY > 0 ? 1.15 : 0.87)
    setPriceScale(Math.max(0.15, Math.min(6, Number(next.toFixed(3)))))
  }

  const activeIsWinning = activeRound
    ? (activeRound.direction === 'up' ? currentPrice > activeRound.startPrice : currentPrice < activeRound.startPrice)
    : false

  const modal = (
    <div
      className="demo-terminal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-labelledby="demo-game-title"
      onClick={(e) => {
        if (e.target === e.currentTarget && !activeRound) onClose()
      }}
    >
      <div className="demo-terminal">
        <div className="demo-terminal__top">
          <div className="demo-terminal__pair">
            <span className="tag tag--lime">ДЕМО СЧЁТ</span>
            <h2 id="demo-game-title" className="sr-only">Демо счёт — биржевой терминал</h2>
            <select
              className="demo-terminal__select"
              value={selectedTicker}
              disabled={activeRound !== null}
              aria-label="Выбор мема"
              onChange={(e) => setSelectedTicker(e.target.value)}
            >
              {assets.map((a) => (
                <option key={a.ticker} value={a.ticker}>
                  {a.ticker} / M · {a.name}
                </option>
              ))}
            </select>
            <div className="demo-terminal__price-wrap">
              <span className={`demo-terminal__price ${upNow ? 'change--up' : 'change--down'}`}>
                {formatPrice(currentPrice)}
              </span>
              <span className={`change ${upNow ? 'change--up' : 'change--down'}`}>
                {changePct >= 0 ? '+' : ''}{changePct.toFixed(2)}%
              </span>
            </div>
            <div className="demo-terminal__kpis mono">
              <div>Макс<strong>{formatPrice(sessionHigh)}</strong></div>
              <div>Мин<strong>{formatPrice(sessionLow)}</strong></div>
              <div>Объём<strong>{formatInt(sessionVol)}</strong></div>
            </div>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <div className="demo-terminal__balance-box">
              <div>
                <span className="mono" style={{ fontSize: '0.6rem', color: 'var(--color-muted)', display: 'block' }}>ДЕМО БАЛАНС</span>
                <strong className="mono" style={{ fontSize: '0.96rem', color: 'var(--color-plum)' }}>
                  {formatPrice(gameState.balance)}
                </strong>
              </div>
              <button
                type="button"
                className="btn btn--sm"
                disabled={activeRound !== null}
                onClick={() => {
                  setLastOutcome(null)
                  setGameState((gs) => ({ ...gs, balance: INITIAL_DEMO_BALANCE }))
                }}
              >
                Сброс
              </button>
            </div>
            <button
              type="button"
              className="btn btn--sm"
              aria-label="Закрыть демо-терминал"
              disabled={activeRound !== null}
              onClick={onClose}
            >
              <CloseIcon width={14} height={14} />
            </button>
          </div>
        </div>

        <div className="demo-terminal__main">
          <div className="demo-terminal__chart-box">
            <div className="chart-terminal__legend mono" style={{ justifyContent: 'space-between', alignItems: 'center' }}>
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: '6px 12px', alignItems: 'center' }}>
                <span className="live-pill">
                  <span className="live-pill__dot" aria-hidden="true" />
                  LIVE 1с
                </span>
                {currentCandle && (
                  <>
                    <span>O <b>{formatPrice(currentCandle.open)}</b></span>
                    <span>H <b>{formatPrice(currentCandle.high)}</b></span>
                    <span>L <b>{formatPrice(currentCandle.low)}</b></span>
                    <span>C <b className={currentCandle.close >= currentCandle.open ? 'is-up' : 'is-down'}>{formatPrice(currentCandle.close)}</b></span>
                  </>
                )}
                {ma7.length > 0 && <span className="ma--7">MA(7) {formatPrice(ma7[ma7.length - 1])}</span>}
                {ma25.length > 0 && <span className="ma--25">MA(25) {formatPrice(ma25[ma25.length - 1])}</span>}
              </div>
              <div className="seg" role="group" aria-label="Масштаб цены">
                <button
                  type="button"
                  className="seg__btn seg__btn--sm"
                  onClick={() => setPriceScale((s) => Math.max(0.15, Number((s * 0.72).toFixed(3))))}
                >
                  Цена +
                </button>
                <button
                  type="button"
                  className="seg__btn seg__btn--sm"
                  onClick={() => setPriceScale((s) => Math.min(6, Number((s * 1.38).toFixed(3))))}
                >
                  Цена −
                </button>
                {Math.abs(priceScale - 1) > 0.02 && (
                  <button
                    type="button"
                    className="seg__btn seg__btn--sm"
                    onClick={() => setPriceScale(1)}
                  >
                    Авто
                  </button>
                )}
              </div>
            </div>

            {activeRound && (
              <div className={`demo-terminal__position mono${activeIsWinning ? ' is-win' : ' is-lose'}`}>
                <span>
                  Позиция: <b>{activeRound.direction === 'up' ? 'ВВЕРХ ↑' : 'ВНИЗ ↓'}</b> · вход {formatPrice(activeRound.startPrice)} · ставка {formatPrice(activeRound.stake)} (×{activeRound.multiplier})
                </span>
                <strong>
                  {activeIsWinning ? 'В плюсе' : 'В минусе'} · {activeRound.remainingSec}с
                </strong>
              </div>
            )}

            <div className="chart__body" style={{ height: 268 }}>
              <div className="chart__plot">
                <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" role="img" aria-label={`Живой график ${selectedTicker}`}>
                  <defs>
                    <clipPath id={clipId}>
                      <rect x="0" y={padTop} width={W} height={priceH} />
                    </clipPath>
                  </defs>
                  {[0, 0.25, 0.5, 0.75, 1].map((p) => {
                    const y = padTop + p * priceH
                    return <line key={p} x1="0" x2={W} y1={y} y2={y} className="chart__grid" />
                  })}
                  {[0.2, 0.4, 0.6, 0.8].map((p) => (
                    <line key={p} x1={p * W} x2={p * W} y1={padTop} y2={H} className="chart__grid" />
                  ))}
                  <line x1="0" x2={W} y1={padTop + priceH + 4} y2={padTop + priceH + 4} className="chart__vol-divider" />
                  <g clipPath={`url(#${clipId})`}>
                    {ma25Path && <path d={ma25Path} className="chart__ma chart__ma--25" />}
                    {ma7Path && <path d={ma7Path} className="chart__ma chart__ma--7" />}
                    {entryY !== null && (
                      <line x1="0" x2={W} y1={entryY} y2={entryY} className="chart__entry-line" />
                    )}
                    <line
                      x1="0"
                      x2={W}
                      y1={spotY}
                      y2={spotY}
                      className={`chart__spot-line ${upNow ? 'chart__spot-line--up' : 'chart__spot-line--down'}`}
                    />
                    {candles.map((c, idx) => {
                      const slot = W / candles.length
                      const x = idx * slot + slot / 2
                      const cw = Math.max(4, Math.min(slot * 0.66, 13))
                      const oY = priceToY(c.open)
                      const cY = priceToY(c.close)
                      const hY = priceToY(c.high)
                      const lY = priceToY(c.low)
                      const up = c.close >= c.open
                      return (
                        <g key={`${c.openTime}-${idx}`}>
                          <line x1={x} x2={x} y1={hY} y2={lY} className={`chart__wick ${up ? 'chart__wick--up' : 'chart__wick--down'}`} />
                          <rect
                            x={x - cw / 2}
                            y={Math.min(oY, cY)}
                            width={cw}
                            height={Math.max(Math.abs(cY - oY), 2)}
                            className={`chart__candle ${up ? 'chart__candle--up' : 'chart__candle--down'}`}
                          />
                        </g>
                      )
                    })}
                  </g>
                  {candles.map((c, idx) => {
                    const slot = W / candles.length
                    const x = idx * slot + slot / 2
                    const cw = Math.max(4, Math.min(slot * 0.66, 13))
                    const up = c.close >= c.open
                    const vh = Math.max(3, (c.volume / maxVol) * (padBottom - 10))
                    return (
                      <rect
                        key={`v-${idx}`}
                        x={x - cw / 2}
                        y={H - vh}
                        width={cw}
                        height={vh}
                        className={`chart__vol ${up ? 'chart__vol--up' : 'chart__vol--down'}`}
                      />
                    )
                  })}
                </svg>
              </div>
              <div
                className="chart__y chart__y--interactive"
                title="Потяните вверх/вниз или прокрутите колёсико, чтобы сжать/растянуть диапазон цены"
                onPointerDown={handleYDrag}
                onWheel={handleYWheel}
                onDoubleClick={() => setPriceScale(1)}
              >
                {yTicks.map((t, i) => <span key={i}>{formatAxisNum(t, yStep)}</span>)}
                {entryY !== null && activeRound && (
                  <span className="chart__y-entry" style={{ top: `${((entryY / H) * 100).toFixed(2)}%` }}>
                    {formatAxisNum(activeRound.startPrice, yStep)}
                  </span>
                )}
                <span
                  className={`chart__y-spot ${upNow ? 'chart__y-spot--up' : 'chart__y-spot--down'}`}
                  style={{ top: `${((spotY / H) * 100).toFixed(2)}%` }}
                >
                  {formatAxisNum(currentPrice, yStep)}
                </span>
              </div>
            </div>
          </div>

          <div className="demo-terminal__book">
            <div className="tabs" role="tablist">
              <button
                type="button"
                role="tab"
                aria-selected={rightTab === 'book'}
                className="tab"
                style={{ flex: 1, padding: '6px 10px', fontSize: '0.74rem' }}
                onClick={() => setRightTab('book')}
              >
                Стакан
              </button>
              <button
                type="button"
                role="tab"
                aria-selected={rightTab === 'history'}
                className="tab"
                style={{ flex: 1, padding: '6px 10px', fontSize: '0.74rem' }}
                onClick={() => setRightTab('history')}
              >
                Сделки ({gameState.history.length})
              </button>
            </div>

            {rightTab === 'book' ? (
              <div className="demo-terminal__book-grid">
                <div>
                  <div className="mono demo-terminal__book-head">
                    <span>Покупка</span><span>Кол-во</span>
                  </div>
                  {orderBookLevels.bids.map((lvl, idx) => (
                    <div key={idx} className="demo-terminal__book-row">
                      <span className="demo-terminal__book-fill demo-terminal__book-fill--bid" style={{ width: `${lvl.pct}%` }} />
                      <span className="change--up strong">{lvl.price.toFixed(2)}</span>
                      <span>{lvl.qty}</span>
                    </div>
                  ))}
                </div>
                <div>
                  <div className="mono demo-terminal__book-head">
                    <span>Продажа</span><span>Кол-во</span>
                  </div>
                  {orderBookLevels.asks.map((lvl, idx) => (
                    <div key={idx} className="demo-terminal__book-row">
                      <span className="demo-terminal__book-fill demo-terminal__book-fill--ask" style={{ width: `${lvl.pct}%` }} />
                      <span className="change--down strong">{lvl.price.toFixed(2)}</span>
                      <span>{lvl.qty}</span>
                    </div>
                  ))}
                </div>
              </div>
            ) : (
              <div style={{ maxHeight: 230, overflowY: 'auto', fontSize: '0.72rem' }} className="mono">
                {gameState.history.length === 0 ? (
                  <p className="aside-text" style={{ marginTop: 12 }}>Сделок пока нет. Выберите направление ниже.</p>
                ) : (
                  gameState.history.slice(0, 10).map((item) => (
                    <div key={item.id} className="demo-terminal__history-row">
                      <span>
                        <b>{item.ticker}</b> {item.direction === 'up' ? '↑' : '↓'} ×{item.multiplier}
                        <br />
                        <span style={{ color: 'var(--color-muted)' }}>{item.startPrice.toFixed(2)} → {item.endPrice.toFixed(2)}</span>
                      </span>
                      <span className={item.won ? 'change--up' : 'change--down'} style={{ fontWeight: 700, textAlign: 'right' }}>
                        {item.won ? `+${formatPrice(item.payout)}` : `-${formatPrice(item.stake)}`}
                        <br />
                        <span style={{ color: 'var(--color-muted)', fontWeight: 400 }}>{item.finishedAt}</span>
                      </span>
                    </div>
                  ))
                )}
              </div>
            )}

            {lastOutcome && (
              <div
                className={`notice ${lastOutcome.won ? 'notice--demo' : 'notice--warn'}`}
                style={{ marginTop: 'auto', marginBottom: 0, padding: '8px 10px', fontSize: '0.74rem' }}
                role="status"
              >
                {lastOutcome.won
                  ? `Победа! ${lastOutcome.ticker}: +${formatPrice(lastOutcome.payout)}`
                  : `Мимо! ${lastOutcome.ticker}: −${formatPrice(lastOutcome.stake)}`}
              </div>
            )}
          </div>
        </div>

        {formError && (
          <p className="form-msg form-msg--err" style={{ margin: 0 }} role="alert">
            {formError}
          </p>
        )}

        <div className="demo-terminal__controls">
          <div>
            <span className="demo-terminal__field-label">ВРЕМЯ ОЖИДАНИЯ И МНОЖИТЕЛЬ</span>
            <div className="seg" role="group" aria-label="Время ожидания">
              {DURATION_OPTIONS.map((opt) => (
                <button
                  key={opt.seconds}
                  type="button"
                  className="seg__btn seg__btn--sm"
                  aria-pressed={durationSec === opt.seconds}
                  disabled={activeRound !== null}
                  onClick={() => setDurationSec(opt.seconds)}
                >
                  {opt.label} · ×{opt.multiplier}
                </button>
              ))}
            </div>
          </div>

          <div>
            <span className="demo-terminal__field-label">
              СТАВКА (ВЫПЛАТА: <b className="change--up">{formatPrice(Math.round(stake * selectedDuration.multiplier))}</b>)
            </span>
            <div className="demo-terminal__chips">
              <div className="seg" role="group" aria-label="Быстрая ставка">
                {STAKE_PRESETS.map((preset) => (
                  <button
                    key={preset}
                    type="button"
                    className="seg__btn seg__btn--sm"
                    aria-pressed={stake === preset}
                    disabled={activeRound !== null}
                    onClick={() => setStake(preset)}
                  >
                    {preset}
                  </button>
                ))}
              </div>
              <input
                type="number"
                min={10}
                step={10}
                className="demo-terminal__input"
                value={stake}
                disabled={activeRound !== null}
                aria-label="Сумма ставки"
                onChange={(e) => setStake(Math.max(0, Number(e.target.value)))}
              />
            </div>
          </div>

          <div className="demo-terminal__actions">
            <button
              type="button"
              className="btn btn--md demo-terminal__trade-btn demo-terminal__trade-btn--buy"
              disabled={activeRound !== null}
              onClick={() => startRound('up')}
            >
              Вверх ↑ (×{selectedDuration.multiplier})
            </button>
            <button
              type="button"
              className="btn btn--md demo-terminal__trade-btn demo-terminal__trade-btn--sell"
              disabled={activeRound !== null}
              onClick={() => startRound('down')}
            >
              Вниз ↓ (×{selectedDuration.multiplier})
            </button>
          </div>
        </div>
      </div>
    </div>
  )

  return typeof document !== 'undefined' ? createPortal(modal, document.body) : modal
}
