/**
 * Lightweight Web Audio synthesizer for casino click/spin/win/loss cues.
 * Zero external audio assets; silently no-ops when AudioContext is unavailable.
 */
function getAudioContext(): AudioContext | null {
  try {
    if (typeof window === 'undefined') return null
    const Ctor =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext
    if (!Ctor) return null
    return new Ctor()
  } catch {
    return null
  }
}

function playTone(
  frequency: number,
  durationSec: number,
  type: OscillatorType = 'triangle',
  volume = 0.06,
  delaySec = 0,
): void {
  const ctx = getAudioContext()
  if (!ctx) return
  try {
    const now = ctx.currentTime + delaySec
    const osc = ctx.createOscillator()
    const gain = ctx.createGain()
    osc.type = type
    osc.frequency.setValueAtTime(frequency, now)
    gain.gain.setValueAtTime(0.0001, now)
    gain.gain.exponentialRampToValueAtTime(volume, now + 0.01)
    gain.gain.exponentialRampToValueAtTime(0.0001, now + durationSec)
    osc.connect(gain)
    gain.connect(ctx.destination)
    osc.start(now)
    osc.stop(now + durationSec + 0.02)
    window.setTimeout(() => {
      void ctx.close().catch(() => {})
    }, Math.ceil((delaySec + durationSec + 0.1) * 1000))
  } catch {
    // ignore browser autoplay / audio errors
  }
}

export function playSpinSound(enabled: boolean): void {
  if (!enabled) return
  playTone(320, 0.08, 'square', 0.03, 0)
  playTone(420, 0.07, 'square', 0.025, 0.07)
}

export function playReelStopSound(enabled: boolean, index: number): void {
  if (!enabled) return
  playTone(220 + index * 55, 0.06, 'triangle', 0.05, 0)
}

export function playWinSound(enabled: boolean, bigWin = false): void {
  if (!enabled) return
  playTone(523.25, 0.14, 'triangle', 0.06, 0)
  playTone(659.25, 0.14, 'triangle', 0.06, 0.09)
  playTone(783.99, 0.22, 'triangle', 0.07, 0.18)
  if (bigWin) {
    playTone(1046.5, 0.35, 'sawtooth', 0.05, 0.28)
  }
}

export function playLossSound(enabled: boolean): void {
  if (!enabled) return
  playTone(260, 0.14, 'sawtooth', 0.035, 0)
  playTone(195, 0.22, 'sawtooth', 0.03, 0.11)
}
