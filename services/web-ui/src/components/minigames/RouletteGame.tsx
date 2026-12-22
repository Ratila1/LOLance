import { useEffect, useMemo, useRef, useState } from 'react'
import {
  formatMinorMoney,
  formatMultiplier,
  parseDetailMap,
  playRouletteApi,
  type MiniGameRoundDto,
  type RouletteColor,
} from '@/api/minigames'
import { playLossSound, playSpinSound, playWinSound } from '@/utils/minigameSound'
import { StakeControls } from './StakeControls'

// Authentic single-zero European roulette wheel order (clockwise starting from 0 at top).
const WHEEL_ORDER = [
  0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23,
  10, 5, 24, 16, 33, 1, 20, 14, 31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26,
] as const

const RED_SET = new Set([1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36])
const SLICE_DEG = 360 / WHEEL_ORDER.length

function numberColor(n: number): RouletteColor {
  if (n === 0) return 'GREEN'
  return RED_SET.has(n) ? 'RED' : 'BLACK'
}

function colorLabel(c: RouletteColor): string {
  if (c === 'RED') return 'Красное'
  if (c === 'BLACK') return 'Чёрное'
  return 'Зелёное (0)'
}

function polar(cx: number, cy: number, r: number, angleDeg: number): [number, number] {
  const rad = ((angleDeg - 90) * Math.PI) / 180
  return [cx + r * Math.cos(rad), cy + r * Math.sin(rad)]
}

function slicePath(cx: number, cy: number, rOuter: number, rInner: number, startDeg: number, endDeg: number): string {
  const [x1, y1] = polar(cx, cy, rOuter, startDeg)
  const [x2, y2] = polar(cx, cy, rOuter, endDeg)
  const [x3, y3] = polar(cx, cy, rInner, endDeg)
  const [x4, y4] = polar(cx, cy, rInner, startDeg)
  return [
    `M ${x1.toFixed(2)} ${y1.toFixed(2)}`,
    `A ${rOuter} ${rOuter} 0 0 1 ${x2.toFixed(2)} ${y2.toFixed(2)}`,
    `L ${x3.toFixed(2)} ${y3.toFixed(2)}`,
    `A ${rInner} ${rInner} 0 0 0 ${x4.toFixed(2)} ${y4.toFixed(2)}`,
    'Z',
  ].join(' ')
}

interface RouletteGameProps {
  stakeMajor: number
  onStakeChange: (next: number) => void
  minStakeMinor: number
  maxStakeMinor: number
  availableMinor: number
  redBlackMultBps: number
  greenMultBps: number
  recentRouletteRounds: MiniGameRoundDto[]
  soundEnabled: boolean
  onRoundSettled: (round: MiniGameRoundDto) => void
  onError: (msg: string | null) => void
}

export function RouletteGame({
  stakeMajor,
  onStakeChange,
  minStakeMinor,
  maxStakeMinor,
  availableMinor,
  redBlackMultBps,
  greenMultBps,
  recentRouletteRounds,
  soundEnabled,
  onRoundSettled,
  onError,
}: RouletteGameProps) {
  const [selectedColor, setSelectedColor] = useState<RouletteColor>('RED')
  const [rotationDeg, setRotationDeg] = useState(0)
  const [spinning, setSpinning] = useState(false)
  const [lastRound, setLastRound] = useState<MiniGameRoundDto | null>(null)
  const [landedNumber, setLandedNumber] = useState<number | null>(null)
  const timerRef = useRef<number | null>(null)

  useEffect(() => {
    return () => {
      if (timerRef.current !== null) window.clearTimeout(timerRef.current)
    }
  }, [])

  const slices = useMemo(() => {
    return WHEEL_ORDER.map((num, idx) => {
      const start = idx * SLICE_DEG - SLICE_DEG / 2
      const end = start + SLICE_DEG
      const mid = idx * SLICE_DEG
      const color = numberColor(num)
      const [tx, ty] = polar(150, 150, 118, mid)
      return { num, start, end, mid, color, tx, ty }
    })
  }, [])

  const recentBalls = useMemo(() => {
    return recentRouletteRounds.slice(0, 14).map((r) => {
      const detail = parseDetailMap(r.outcomeDetail)
      const num = Number(detail.number ?? r.outcomeCode.split(':')[1] ?? 0)
      return {
        id: r.roundId,
        num: Number.isFinite(num) ? num : 0,
        color: numberColor(Number.isFinite(num) ? num : 0),
        won: r.won,
      }
    })
  }, [recentRouletteRounds])

  const stakeMinor = Math.round(stakeMajor * 100)
  const canBet = !spinning && stakeMinor >= minStakeMinor && stakeMinor <= maxStakeMinor && stakeMinor <= availableMinor
  const potentialMultBps = selectedColor === 'GREEN' ? greenMultBps : redBlackMultBps
  const potentialPayout = Math.floor((stakeMinor * potentialMultBps) / 10_000)

  async function handleSpin() {
    if (!canBet) return
    onError(null)
    setSpinning(true)
    setLastRound(null)
    playSpinSound(soundEnabled)

    try {
      const round = await playRouletteApi(stakeMinor, selectedColor)
      const detail = parseDetailMap(round.outcomeDetail)
      const rolledNum = Number(detail.number ?? round.outcomeCode.split(':')[1] ?? 0)
      const safeNum = Number.isFinite(rolledNum) && rolledNum >= 0 && rolledNum <= 36 ? rolledNum : 0
      const idx = WHEEL_ORDER.indexOf(safeNum as (typeof WHEEL_ORDER)[number])
      const targetSliceAngle = idx >= 0 ? idx * SLICE_DEG : 0
      // Rotate clockwise so the winning slice lands directly under the top pointer (0 deg).
      const desiredMod = (360 - targetSliceAngle) % 360

      setRotationDeg((prev) => {
        const currentMod = ((prev % 360) + 360) % 360
        const delta = (desiredMod - currentMod + 360) % 360
        return prev + 360 * 5 + delta
      })

      timerRef.current = window.setTimeout(() => {
        setSpinning(false)
        setLandedNumber(safeNum)
        setLastRound(round)
        onRoundSettled(round)
        if (round.won) {
          playWinSound(soundEnabled, selectedColor === 'GREEN')
        } else {
          playLossSound(soundEnabled)
        }
      }, 2800)
    } catch (err) {
      setSpinning(false)
      onError(err instanceof Error ? err.message : 'Не удалось сыграть в рулетку.')
    }
  }

  return (
    <div className="mg-game-grid">
      <section className="card mg-stage mg-stage--pink" aria-label="Колесо рулетки">
        <div className="mg-stage__top">
          <div>
            <p className="eyebrow">Игра / 01 · 0–36</p>
            <h3 className="mg-game-title">Колесо фортуны</h3>
          </div>
          <span className="mg-poster-tag mg-poster-tag--pink">RTP 97.3%</span>
        </div>

        <div className="mg-roulette-wrap">
          <div className="mg-wheel-pointer" aria-hidden="true" />
          <svg
            className="mg-roulette-svg"
            viewBox="0 0 300 300"
            role="img"
            aria-label="Колесо европейской рулетки"
            style={{
              transform: `rotate(${rotationDeg}deg)`,
              transition: spinning ? 'transform 2.75s cubic-bezier(0.12, 0.85, 0.14, 1)' : 'none',
            }}
          >
            <circle cx="150" cy="150" r="144" fill="#201637" />
            <circle cx="150" cy="150" r="138" fill="#eaff61" />
            <circle cx="150" cy="150" r="134" fill="#201637" />
            {slices.map((s) => (
              <g key={s.num}>
                <path
                  d={slicePath(150, 150, 132, 82, s.start, s.end)}
                  fill={s.color === 'GREEN' ? '#15803d' : s.color === 'RED' ? '#c92a49' : '#1d1729'}
                  stroke="#fffdf5"
                  strokeWidth="1.2"
                />
                <text
                  x={s.tx}
                  y={s.ty}
                  fill="#fffdf5"
                  fontSize="9.5"
                  fontWeight="700"
                  fontFamily="var(--font-mono)"
                  textAnchor="middle"
                  dominantBaseline="central"
                  transform={`rotate(${s.mid} ${s.tx} ${s.ty})`}
                >
                  {s.num}
                </text>
              </g>
            ))}
            <circle cx="150" cy="150" r="78" fill="#2b1f47" stroke="#eaff61" strokeWidth="3" />
            <circle cx="150" cy="150" r="46" fill="#201637" stroke="#fffdf5" strokeWidth="2" />
            <circle cx="150" cy="150" r="12" fill="#eaff61" />
          </svg>
          <div className="mg-wheel-center-badge" aria-live="polite">
            {spinning ? (
              <span>•••</span>
            ) : landedNumber !== null ? (
              <span className={`mg-ball-num mg-ball-num--${numberColor(landedNumber).toLowerCase()}`}>
                {landedNumber}
              </span>
            ) : (
              <span>0–36</span>
            )}
          </div>
        </div>

        <div className="mg-last-balls" aria-label="Последние выпавшие числа">
          <span className="mg-last-balls__label">История:</span>
          {recentBalls.length === 0 ? (
            <span className="mg-hint">Сыграйте первый раунд</span>
          ) : (
            recentBalls.map((b) => (
              <span
                key={b.id}
                className={`mg-ball mg-ball--${b.color.toLowerCase()}${b.won ? ' mg-ball--win' : ''}`}
                title={`${b.num} (${colorLabel(b.color)})`}
              >
                {b.num}
              </span>
            ))
          )}
        </div>

        {lastRound && (
          <div className={`mg-result ${lastRound.won ? 'mg-result--win' : 'mg-result--loss'}`} role="status">
            <strong>{lastRound.won ? 'ПОБЕДА!' : 'МИМО'}</strong>
            <span>
              Выпало {landedNumber} ({colorLabel(numberColor(landedNumber ?? 0))})
            </span>
            <span className="mono mg-result__amount">
              {lastRound.netMinor >= 0 ? '+' : ''}
              {formatMinorMoney(lastRound.netMinor)}
            </span>
          </div>
        )}
      </section>

      <section className="card mg-controls" aria-label="Ставка в рулетке">
        <div>
          <p className="eyebrow">Шаг 1 · Цвет</p>
          <div className="mg-color-grid" role="radiogroup" aria-label="Выбор цвета рулетки">
            {(['RED', 'GREEN', 'BLACK'] as const).map((color) => {
              const active = selectedColor === color
              const multBps = color === 'GREEN' ? greenMultBps : redBlackMultBps
              const chance = color === 'GREEN' ? '2.7%' : '48.6%'
              return (
                <button
                  key={color}
                  type="button"
                  role="radio"
                  aria-checked={active}
                  disabled={spinning}
                  className={`mg-color-btn mg-color-btn--${color.toLowerCase()}${active ? ' mg-color-btn--active' : ''}`}
                  onClick={() => setSelectedColor(color)}
                >
                  <span className="mg-color-btn__name">{colorLabel(color)}</span>
                  <span className="mg-color-btn__mult">{formatMultiplier(multBps)}</span>
                  <span className="mg-color-btn__chance">шанс {chance}</span>
                </button>
              )
            })}
          </div>
        </div>

        <StakeControls
          stakeMajor={stakeMajor}
          minStakeMinor={minStakeMinor}
          maxStakeMinor={maxStakeMinor}
          availableMinor={availableMinor}
          disabled={spinning}
          onChange={onStakeChange}
        />

        <div className="mg-summary-box">
          <div>
            <span>Потенциальная выплата</span>
            <strong className="mono">{formatMinorMoney(potentialPayout)}</strong>
          </div>
          <div>
            <span>Чистая прибыль</span>
            <strong className="mono mg-pos">+{formatMinorMoney(Math.max(0, potentialPayout - stakeMinor))}</strong>
          </div>
        </div>

        <button
          type="button"
          className="btn btn--primary mg-play-btn"
          disabled={!canBet}
          onClick={() => void handleSpin()}
        >
          {spinning ? 'Крутим колесо…' : `Поставить ${formatMinorMoney(stakeMinor)} на ${colorLabel(selectedColor)}`}
        </button>
      </section>
    </div>
  )
}
