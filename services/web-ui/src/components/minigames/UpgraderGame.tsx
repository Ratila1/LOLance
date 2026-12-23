import { useEffect, useMemo, useRef, useState } from 'react'
import {
  formatMinorMoney,
  formatMultiplier,
  parseDetailMap,
  playUpgraderApi,
  type MiniGameRoundDto,
} from '@/api/minigames'
import { playLossSound, playSpinSound, playWinSound } from '@/utils/minigameSound'
import { StakeControls } from './StakeControls'

const MULTIPLIER_PRESETS_BPS = [15_000, 20_000, 30_000, 50_000, 100_000] as const

function describeArc(cx: number, cy: number, r: number, startAngleDeg: number, endAngleDeg: number): string {
  const clamped = Math.min(359.99, Math.max(0.1, endAngleDeg - startAngleDeg))
  const startRad = ((startAngleDeg - 90) * Math.PI) / 180
  const endRad = ((startAngleDeg + clamped - 90) * Math.PI) / 180
  const x1 = cx + r * Math.cos(startRad)
  const y1 = cy + r * Math.sin(startRad)
  const x2 = cx + r * Math.cos(endRad)
  const y2 = cy + r * Math.sin(endRad)
  const largeArc = clamped > 180 ? 1 : 0
  return `M ${x1.toFixed(2)} ${y1.toFixed(2)} A ${r} ${r} 0 ${largeArc} 1 ${x2.toFixed(2)} ${y2.toFixed(2)}`
}

interface UpgraderGameProps {
  stakeMajor: number
  onStakeChange: (next: number) => void
  minStakeMinor: number
  maxStakeMinor: number
  availableMinor: number
  rtpBps: number
  minMultiplierBps: number
  maxMultiplierBps: number
  soundEnabled: boolean
  onRoundSettled: (round: MiniGameRoundDto) => void
  onError: (msg: string | null) => void
}

export function UpgraderGame({
  stakeMajor,
  onStakeChange,
  minStakeMinor,
  maxStakeMinor,
  availableMinor,
  rtpBps,
  minMultiplierBps,
  maxMultiplierBps,
  soundEnabled,
  onRoundSettled,
  onError,
}: UpgraderGameProps) {
  const [targetMultiplierBps, setTargetMultiplierBps] = useState(20_000)
  const [pointerAngle, setPointerAngle] = useState(0)
  const [spinning, setSpinning] = useState(false)
  const [lastRound, setLastRound] = useState<MiniGameRoundDto | null>(null)
  const timerRef = useRef<number | null>(null)

  useEffect(() => {
    return () => {
      if (timerRef.current !== null) window.clearTimeout(timerRef.current)
    }
  }, [])

  const winChanceBps = useMemo(() => {
    const raw = Math.floor((rtpBps * 10_000) / targetMultiplierBps)
    return Math.max(100, Math.min(8_000, raw))
  }, [rtpBps, targetMultiplierBps])

  const winChancePct = winChanceBps / 100
  const winArcDeg = (winChanceBps / 10_000) * 360
  const stakeMinor = Math.round(stakeMajor * 100)
  const potentialPayout = Math.floor((stakeMinor * targetMultiplierBps) / 10_000)
  const canBet = !spinning && stakeMinor >= minStakeMinor && stakeMinor <= maxStakeMinor && stakeMinor <= availableMinor
  const upgraderWinClass =
    !spinning && lastRound?.won
      ? lastRound.multiplierBps >= 100_000
        ? ' mg-upgrader-wrap--jackpot'
        : ' mg-upgrader-wrap--win'
      : ''

  async function handleSpin() {
    if (!canBet) return
    onError(null)
    setSpinning(true)
    setLastRound(null)
    playSpinSound(soundEnabled)

    try {
      const round = await playUpgraderApi(stakeMinor, targetMultiplierBps)
      const detail = parseDetailMap(round.outcomeDetail)
      const rollBps = Number(detail.rollBps ?? 0)
      const safeRoll = Number.isFinite(rollBps) ? Math.max(0, Math.min(9999, rollBps)) : 0
      const targetAngleMod = (safeRoll / 10_000) * 360

      setPointerAngle((prev) => {
        const currentMod = ((prev % 360) + 360) % 360
        const delta = (targetAngleMod - currentMod + 360) % 360
        return prev + 360 * 5 + delta
      })

      timerRef.current = window.setTimeout(() => {
        setSpinning(false)
        setLastRound(round)
        onRoundSettled(round)
        if (round.won) {
          playWinSound(soundEnabled, targetMultiplierBps >= 50_000)
        } else {
          playLossSound(soundEnabled)
        }
      }, 2400)
    } catch (err) {
      setSpinning(false)
      onError(err instanceof Error ? err.message : 'Не удалось прокрутить апгрейдер.')
    }
  }

  return (
    <div className="mg-game-grid">
      <section className="card mg-stage mg-stage--lime" aria-label="Колесо апгрейдера">
        <div className="mg-stage__top">
          <div>
            <p className="eyebrow">Игра / 03 · до ×10</p>
            <h3 className="mg-game-title">Апгрейдер</h3>
          </div>
          <span className="mg-poster-tag mg-poster-tag--lime">RTP {(rtpBps / 100).toFixed(0)}%</span>
        </div>

        <div className={`mg-upgrader-wrap${upgraderWinClass}`}>
          <svg className="mg-upgrader-svg" viewBox="0 0 280 280" role="img" aria-label="Колесо апгрейдера">
            <circle cx="140" cy="140" r="126" fill="#201637" />
            <circle cx="140" cy="140" r="110" fill="none" stroke="#3a2d57" strokeWidth="26" />
            <path
              d={describeArc(140, 140, 110, 0, winArcDeg)}
              fill="none"
              stroke="#eaff61"
              strokeWidth="26"
              strokeLinecap="butt"
            />
            <path
              d={describeArc(140, 140, 110, 0, winArcDeg)}
              fill="none"
              stroke="#1f6b47"
              strokeWidth="4"
              opacity="0.7"
            />
            <circle cx="140" cy="140" r="88" fill="#fffdf5" stroke="#201637" strokeWidth="3" />

            <g
              style={{
                transformOrigin: '140px 140px',
                transform: `rotate(${pointerAngle}deg)`,
                transition: spinning ? 'transform 2.35s cubic-bezier(0.1, 0.88, 0.12, 1)' : 'none',
              }}
            >
              <polygon points="140,6 150,28 130,28" fill="#c92a49" stroke="#201637" strokeWidth="2" />
              <line x1="140" y1="28" x2="140" y2="54" stroke="#c92a49" strokeWidth="3" />
            </g>
          </svg>

          <div className="mg-upgrader-center">
            <span className="mg-upgrader-chance">{winChancePct.toFixed(1)}%</span>
            <span className="mg-upgrader-mult">{formatMultiplier(targetMultiplierBps)}</span>
            <span className="mg-hint">шанс победы</span>
          </div>
        </div>

        <p className="mg-hint" style={{ textAlign: 'center' }}>
          Попадёт стрелка в <strong>лаймовый сектор</strong> — ставка умножается на {formatMultiplier(targetMultiplierBps)}.
        </p>

        {lastRound && (
          <div className={`mg-result ${lastRound.won ? 'mg-result--win' : 'mg-result--loss'}`} role="status">
            <strong>{lastRound.won ? 'АПГРЕЙД ЗАШЁЛ!' : 'НЕ ПОВЕЗЛО'}</strong>
            <span>Ролл: {((Number(parseDetailMap(lastRound.outcomeDetail).rollBps ?? 0)) / 100).toFixed(2)}%</span>
            <span className="mono mg-result__amount">
              {lastRound.netMinor >= 0 ? '+' : ''}
              {formatMinorMoney(lastRound.netMinor)}
            </span>
          </div>
        )}
      </section>

      <section className="card mg-controls" aria-label="Настройка апгрейдера">
        <div>
          <div className="mg-stake__head">
            <label className="mg-label" htmlFor="mg-mult-range">Целевой множитель</label>
            <strong className="mono" style={{ fontSize: '1.1rem' }}>{formatMultiplier(targetMultiplierBps)}</strong>
          </div>

          <input
            id="mg-mult-range"
            className="mg-range"
            type="range"
            min={minMultiplierBps}
            max={maxMultiplierBps}
            step={1000}
            value={targetMultiplierBps}
            disabled={spinning}
            onChange={(e) => setTargetMultiplierBps(Number(e.target.value))}
          />

          <div className="mg-chips" role="group" aria-label="Пресеты множителя">
            {MULTIPLIER_PRESETS_BPS.map((bps) => (
              <button
                key={bps}
                type="button"
                className={`mg-chip${targetMultiplierBps === bps ? ' mg-chip--active' : ''}`}
                disabled={spinning}
                onClick={() => setTargetMultiplierBps(bps)}
              >
                {formatMultiplier(bps)}
              </button>
            ))}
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
            <span>Шанс апгрейда</span>
            <strong className="mono">{winChancePct.toFixed(2)}%</strong>
          </div>
          <div>
            <span>При победе</span>
            <strong className="mono mg-pos">{formatMinorMoney(potentialPayout)}</strong>
          </div>
        </div>

        <button
          type="button"
          className="btn btn--primary mg-play-btn"
          disabled={!canBet}
          onClick={() => void handleSpin()}
        >
          {spinning ? 'Апгрейдим…' : `Апгрейд ${formatMinorMoney(stakeMinor)} → ${formatMinorMoney(potentialPayout)}`}
        </button>
      </section>
    </div>
  )
}
