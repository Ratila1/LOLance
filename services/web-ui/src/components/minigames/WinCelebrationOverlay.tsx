import { useEffect, useMemo, useState } from 'react'
import { formatMinorMoney, formatMultiplier } from '@/api/minigames'

export type WinTier = 'win' | 'big' | 'jackpot' | 'legendary'

export interface WinCelebrationPayload {
  roundId: string
  gameLabel: string
  outcomeLabel: string
  payoutMinor: number
  netMinor: number
  multiplierBps: number
  tier: WinTier
}

export function getWinTier(multiplierBps: number, outcomeCode?: string): WinTier {
  if (outcomeCode === 'TRIPLE_SEVEN' || multiplierBps >= 90_000) return 'legendary' // 777 или <= ~10% шанс (>= 9x)
  if (multiplierBps >= 50_000) return 'jackpot' // >= 5x
  if (multiplierBps >= 30_000) return 'big'     // >= 3x
  return 'win'
}

const TIER_DURATION_MS: Record<WinTier, number> = {
  win: 2600,
  big: 3300,
  jackpot: 4100,
  legendary: 5200,
}

const TIER_TITLE: Record<WinTier, string> = {
  win: 'ЗАНОС!',
  big: 'КРУПНЫЙ ЗАНОС!',
  jackpot: 'МЕГА ДЖЕКПОТ!',
  legendary: 'ЛЕГЕНДА!',
}

const PARTICLE_COUNT: Record<WinTier, number> = {
  win: 32,
  big: 54,
  jackpot: 80,
  legendary: 112,
}

const PARTICLE_COLORS = [
  '#eaff61', // lime
  '#ff85b3', // pink
  '#b4a7f5', // lavender
  '#34d399', // emerald
  '#fbbf24', // gold
  '#ffffff', // white
]

const LEGENDARY_COLORS = [
  '#ffd700', // pure gold
  '#fff3a1', // bright gold
  '#ff2e88', // neon magenta
  '#eaff61', // electric lime
  '#7c3aed', // royal violet
  '#ffffff', // white
]

const PARTICLE_GLYPHS = ['★', '✦', '●', '◆', '▲', '💸', '✨']
const LEGENDARY_GLYPHS = ['👑', '💎', '⚡', '🔥', '★', '✨', '💰', '7️⃣']

function hashSeed(input: string): number {
  let h = 2166136261
  for (let i = 0; i < input.length; i++) {
    h ^= input.charCodeAt(i)
    h = Math.imul(h, 16777619)
  }
  return h >>> 0
}

function nextRand(state: { value: number }): number {
  state.value = (Math.imul(state.value, 1664525) + 1013904223) >>> 0
  return state.value / 0x100000000
}

interface WinCelebrationOverlayProps {
  payload: WinCelebrationPayload
  onDone: () => void
}

/** Современная нео-бруталистская анимация победы с конфетти, лучами и count-up. */
export function WinCelebrationOverlay({ payload, onDone }: WinCelebrationOverlayProps) {
  const { roundId, gameLabel, outcomeLabel, payoutMinor, netMinor, multiplierBps, tier } = payload
  const [displayAmount, setDisplayAmount] = useState(0)

  const particles = useMemo(() => {
    const rng = { value: hashSeed(roundId) || 1337 }
    const count = PARTICLE_COUNT[tier]
    const palette = tier === 'legendary' ? LEGENDARY_COLORS : PARTICLE_COLORS
    const glyphs = tier === 'legendary' ? LEGENDARY_GLYPHS : PARTICLE_GLYPHS
    return Array.from({ length: count }, (_, idx) => {
      const wave = tier === 'legendary' && idx >= count / 2 ? 1 : 0
      const angle = (Math.PI * 2 * idx) / count + (nextRand(rng) - 0.5) * 0.45
      const distance =
        (tier === 'legendary' ? 46 : tier === 'jackpot' ? 42 : tier === 'big' ? 36 : 28) +
        nextRand(rng) * (tier === 'legendary' ? 40 : 34)
      const tx = Math.cos(angle) * distance
      const ty = Math.sin(angle) * distance - 6 - nextRand(rng) * 16
      const rot = (nextRand(rng) - 0.5) * (tier === 'legendary' ? 1200 : 900)
      const delay = nextRand(rng) * 180 + wave * 360
      const size = (tier === 'legendary' ? 16 : tier === 'jackpot' ? 14 : 11) + nextRand(rng) * 16
      const color = palette[Math.floor(nextRand(rng) * palette.length)]
      const glyph = glyphs[Math.floor(nextRand(rng) * glyphs.length)]
      const duration = (tier === 'legendary' ? 1350 : 1100) + nextRand(rng) * 950
      return { idx, tx, ty, rot, delay, size, color, glyph, duration }
    })
  }, [roundId, tier])

  // Плавный count-up суммы выигрыша
  useEffect(() => {
    const target = Math.max(0, netMinor)
    const countDuration =
      tier === 'legendary' ? 1850 : tier === 'jackpot' ? 1400 : tier === 'big' ? 1050 : 750
    const start = performance.now()
    let rafId = 0

    const tick = (now: number) => {
      const progress = Math.min(1, (now - start) / countDuration)
      // easeOutExpo
      const eased = progress === 1 ? 1 : 1 - Math.pow(2, -10 * progress)
      setDisplayAmount(Math.round(target * eased))
      if (progress < 1) {
        rafId = window.requestAnimationFrame(tick)
      }
    }

    rafId = window.requestAnimationFrame(tick)
    return () => window.cancelAnimationFrame(rafId)
  }, [netMinor, tier])

  useEffect(() => {
    const timeoutId = window.setTimeout(onDone, TIER_DURATION_MS[tier])
    return () => window.clearTimeout(timeoutId)
  }, [tier, onDone])

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onDone()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [onDone])

  return (
    <div
      className={`mg-win-fx mg-win-fx--${tier}`}
      role="status"
      aria-live="polite"
      aria-label={`${TIER_TITLE[tier]} +${formatMinorMoney(netMinor)}`}
      onClick={onDone}
    >
      <div className="mg-win-fx__flash" aria-hidden="true" />
      <div className="mg-win-fx__rays" aria-hidden="true" />
      {tier === 'legendary' && <div className="mg-win-fx__rays mg-win-fx__rays--reverse" aria-hidden="true" />}
      <div className="mg-win-fx__ring" aria-hidden="true" />
      {tier !== 'win' && <div className="mg-win-fx__ring mg-win-fx__ring--delay" aria-hidden="true" />}
      {tier === 'legendary' && <div className="mg-win-fx__ring mg-win-fx__ring--third" aria-hidden="true" />}

      <div className="mg-win-fx__particles" aria-hidden="true">
        {particles.map((p) => (
          <span
            key={p.idx}
            className="mg-win-fx__particle"
            style={{
              ['--tx' as string]: `${p.tx.toFixed(1)}vw`,
              ['--ty' as string]: `${p.ty.toFixed(1)}vh`,
              ['--rot' as string]: `${p.rot.toFixed(0)}deg`,
              ['--delay' as string]: `${p.delay.toFixed(0)}ms`,
              ['--dur' as string]: `${p.duration.toFixed(0)}ms`,
              fontSize: `${p.size.toFixed(0)}px`,
              color: p.color,
            }}
          >
            {p.glyph}
          </span>
        ))}
      </div>

      <div className="mg-win-fx__card">
        {tier === 'legendary' && (
          <div className="mg-win-fx__crown" aria-hidden="true">
            👑
          </div>
        )}
        <span className="mg-win-fx__eyebrow">
          {tier === 'legendary' ? `⚡ ${gameLabel} · ${formatMultiplier(multiplierBps)} · РЕДКИЙ ШАНС` : `${gameLabel} · ${formatMultiplier(multiplierBps)}`}
        </span>
        <strong className="mg-win-fx__title">{TIER_TITLE[tier]}</strong>
        <span className="mg-win-fx__combo">{outcomeLabel}</span>
        <div className="mg-win-fx__amount mono">+{formatMinorMoney(displayAmount)}</div>
        <span className="mg-win-fx__sub mono">Выплата: {formatMinorMoney(payoutMinor)}</span>
      </div>
    </div>
  )
}
