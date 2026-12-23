import { useEffect, useRef, useState } from 'react'
import {
  formatMinorMoney,
  parseDetailMap,
  playSlotsApi,
  type MiniGameRoundDto,
  type SlotSymbol,
} from '@/api/minigames'
import { playLossSound, playReelStopSound, playSpinSound, playWinSound } from '@/utils/minigameSound'
import { StakeControls } from './StakeControls'

const SYMBOLS: readonly SlotSymbol[] = ['CHERRY', 'LEMON', 'BELL', 'STAR', 'DIAMOND', 'SEVEN']

const SYMBOL_META: Record<SlotSymbol, { icon: string; label: string }> = {
  CHERRY: { icon: '🍒', label: 'Вишня' },
  LEMON: { icon: '🍋', label: 'Лимон' },
  BELL: { icon: '🔔', label: 'Колокол' },
  STAR: { icon: '⭐', label: 'Звезда' },
  DIAMOND: { icon: '💎', label: 'Алмаз' },
  SEVEN: { icon: '7️⃣', label: 'Семёрка' },
}

const PAYTABLE = [
  { combo: '7️⃣ 7️⃣ 7️⃣', label: 'Джекпот 777', mult: '×100' },
  { combo: '💎 💎 💎', label: 'Три алмаза', mult: '×40' },
  { combo: '⭐ ⭐ ⭐', label: 'Три звезды', mult: '×20' },
  { combo: '🔔 🔔 🔔', label: 'Три колокола', mult: '×12' },
  { combo: '🍋 🍋 🍋', label: 'Три лимона', mult: '×8' },
  { combo: '🍒 🍒 🍒', label: 'Три вишни', mult: '×6' },
  { combo: '7️⃣ 7️⃣ •', label: 'Пара семёрок', mult: '×5' },
  { combo: '💎 💎 •', label: 'Пара алмазов', mult: '×3' },
  { combo: '🍒 🍒 •', label: 'Пара вишен', mult: '×1.75' },
  { combo: '⭐ ⭐ •', label: 'Пара звёзд', mult: '×1.5' },
] as const

const COMBO_LABELS: Record<string, string> = {
  TRIPLE_SEVEN: 'ДЖЕКПОТ 777!',
  TRIPLE_DIAMOND: 'ТРИ АЛМАЗА!',
  TRIPLE_STAR: 'ТРИ ЗВЕЗДЫ!',
  TRIPLE_BELL: 'ТРИ КОЛОКОЛА!',
  TRIPLE_LEMON: 'ТРИ ЛИМОНА!',
  TRIPLE_CHERRY: 'ТРИ ВИШНИ!',
  PAIR_SEVEN: 'ПАРА СЕМЁРОК!',
  PAIR_DIAMOND: 'ПАРА АЛМАЗОВ!',
  PAIR_CHERRY: 'ПАРА ВИШЕН!',
  PAIR_STAR: 'ПАРА ЗВЁЗД!',
  NO_MATCH: 'Без совпадений',
}

function parseReels(detail: string): [SlotSymbol, SlotSymbol, SlotSymbol] {
  const map = parseDetailMap(detail)
  const parts = (map.reels ?? '').split(',').map((s) => s.trim().toUpperCase())
  const valid = (s: string): SlotSymbol =>
    (SYMBOLS as readonly string[]).includes(s) ? (s as SlotSymbol) : 'CHERRY'
  return [valid(parts[0] ?? ''), valid(parts[1] ?? ''), valid(parts[2] ?? '')]
}

interface SlotsGameProps {
  stakeMajor: number
  onStakeChange: (next: number) => void
  minStakeMinor: number
  maxStakeMinor: number
  availableMinor: number
  soundEnabled: boolean
  onRoundSettled: (round: MiniGameRoundDto) => void
  onError: (msg: string | null) => void
}

export function SlotsGame({
  stakeMajor,
  onStakeChange,
  minStakeMinor,
  maxStakeMinor,
  availableMinor,
  soundEnabled,
  onRoundSettled,
  onError,
}: SlotsGameProps) {
  const [reels, setReels] = useState<[SlotSymbol, SlotSymbol, SlotSymbol]>(['SEVEN', 'CHERRY', 'SEVEN'])
  const [reelSpinning, setReelSpinning] = useState<[boolean, boolean, boolean]>([false, false, false])
  const [busy, setBusy] = useState(false)
  const [lastRound, setLastRound] = useState<MiniGameRoundDto | null>(null)
  const timersRef = useRef<number[]>([])
  const intervalRef = useRef<number | null>(null)

  useEffect(() => {
    return () => {
      if (intervalRef.current !== null) window.clearInterval(intervalRef.current)
      timersRef.current.forEach((id) => window.clearTimeout(id))
    }
  }, [])

  function clearTimers() {
    if (intervalRef.current !== null) {
      window.clearInterval(intervalRef.current)
      intervalRef.current = null
    }
    timersRef.current.forEach((id) => window.clearTimeout(id))
    timersRef.current = []
  }

  const stakeMinor = Math.round(stakeMajor * 100)
  const canBet = !busy && stakeMinor >= minStakeMinor && stakeMinor <= maxStakeMinor && stakeMinor <= availableMinor
  const slotsWinClass =
    !busy && lastRound?.won
      ? lastRound.multiplierBps >= 100_000
        ? ' mg-slots-machine--jackpot'
        : ' mg-slots-machine--win'
      : ''

  async function handleSpin() {
    if (!canBet) return
    onError(null)
    clearTimers()
    setBusy(true)
    setLastRound(null)
    setReelSpinning([true, true, true])
    playSpinSound(soundEnabled)

    const spinFlags: [boolean, boolean, boolean] = [true, true, true]
    intervalRef.current = window.setInterval(() => {
      setReels((prev) => [
        spinFlags[0] ? SYMBOLS[Math.floor(Math.random() * SYMBOLS.length)] : prev[0],
        spinFlags[1] ? SYMBOLS[Math.floor(Math.random() * SYMBOLS.length)] : prev[1],
        spinFlags[2] ? SYMBOLS[Math.floor(Math.random() * SYMBOLS.length)] : prev[2],
      ])
    }, 85)

    try {
      const round = await playSlotsApi(stakeMinor)
      const finalReels = parseReels(round.outcomeDetail)

      const stops = [650, 1150, 1650]
      stops.forEach((delay, idx) => {
        const id = window.setTimeout(() => {
          spinFlags[idx] = false
          setReels((prev) => {
            const next: [SlotSymbol, SlotSymbol, SlotSymbol] = [...prev] as [SlotSymbol, SlotSymbol, SlotSymbol]
            next[idx] = finalReels[idx]
            return next
          })
          setReelSpinning((prev) => {
            const next: [boolean, boolean, boolean] = [...prev] as [boolean, boolean, boolean]
            next[idx] = false
            return next
          })
          playReelStopSound(soundEnabled, idx)

          if (idx === 2) {
            if (intervalRef.current !== null) {
              window.clearInterval(intervalRef.current)
              intervalRef.current = null
            }
            setBusy(false)
            setLastRound(round)
            onRoundSettled(round)
            if (round.won) {
              playWinSound(soundEnabled, round.multiplierBps >= 120_000)
            } else {
              playLossSound(soundEnabled)
            }
          }
        }, delay)
        timersRef.current.push(id)
      })
    } catch (err) {
      clearTimers()
      setReelSpinning([false, false, false])
      setBusy(false)
      onError(err instanceof Error ? err.message : 'Не удалось крутить слоты.')
    }
  }

  return (
    <div className="mg-game-grid">
      <section className="card mg-stage mg-stage--lavender" aria-label="Слот-машина 777">
        <div className="mg-stage__top">
          <div>
            <p className="eyebrow">Игра / 02 · джекпот ×100</p>
            <h3 className="mg-game-title">Слоты 777</h3>
          </div>
          <span className="mg-poster-tag mg-poster-tag--lavender">RTP ~94.8%</span>
        </div>

        <div className={`mg-slots-machine${slotsWinClass}`}>
          <div className="mg-slots-marquee">
            <span>★ 777 ★</span>
            <span>ВИШНИ</span>
            <span>АЛМАЗЫ</span>
            <span>★ ×100 ★</span>
          </div>

          <div className="mg-reels" role="region" aria-label="Барабаны слотов">
            {reels.map((symbol, idx) => {
              const meta = SYMBOL_META[symbol]
              const wonCell = !busy && lastRound?.won
              return (
                <div
                  key={idx}
                  className={`mg-reel${reelSpinning[idx] ? ' mg-reel--spin' : ''}${wonCell ? ' mg-reel--win' : ''}`}
                  aria-label={`Барабан ${idx + 1}: ${meta.label}`}
                >
                  <span className="mg-reel__icon" aria-hidden="true">{meta.icon}</span>
                  <span className="mg-reel__label">{meta.label}</span>
                </div>
              )
            })}
          </div>

          <div className="mg-slots-payline" aria-hidden="true" />
        </div>

        {lastRound && (
          <div className={`mg-result ${lastRound.won ? 'mg-result--win' : 'mg-result--loss'}`} role="status">
            <strong>{COMBO_LABELS[lastRound.outcomeCode] ?? lastRound.outcomeCode}</strong>
            <span>{reels.map((s) => SYMBOL_META[s].icon).join(' ')}</span>
            <span className="mono mg-result__amount">
              {lastRound.netMinor >= 0 ? '+' : ''}
              {formatMinorMoney(lastRound.netMinor)}
            </span>
          </div>
        )}

        <div className="mg-paytable">
          <p className="eyebrow" style={{ marginBottom: 8 }}>Таблица выплат</p>
          <div className="mg-paytable__grid">
            {PAYTABLE.map((row) => (
              <div key={row.combo} className="mg-paytable__row">
                <span>{row.combo}</span>
                <span className="mg-paytable__name">{row.label}</span>
                <strong className="mono">{row.mult}</strong>
              </div>
            ))}
          </div>
        </div>
      </section>

      <section className="card mg-controls" aria-label="Ставка в слотах">
        <StakeControls
          stakeMajor={stakeMajor}
          minStakeMinor={minStakeMinor}
          maxStakeMinor={maxStakeMinor}
          availableMinor={availableMinor}
          disabled={busy}
          onChange={onStakeChange}
        />

        <div className="mg-summary-box">
          <div>
            <span>Джекпот 777</span>
            <strong className="mono mg-pos">{formatMinorMoney(stakeMinor * 100)}</strong>
          </div>
          <div>
            <span>Три алмаза</span>
            <strong className="mono">{formatMinorMoney(stakeMinor * 40)}</strong>
          </div>
        </div>

        <button
          type="button"
          className="btn btn--primary mg-play-btn"
          disabled={!canBet}
          onClick={() => void handleSpin()}
        >
          {busy ? 'Барабаны крутятся…' : `КРУТИТЬ за ${formatMinorMoney(stakeMinor)}`}
        </button>

        <p className="mg-hint">
          Исход определяется на сервере через <code>SecureRandom</code> и рассчитывается против банка <strong>System Treasury</strong>.
        </p>
      </section>
    </div>
  )
}
