import { formatMinorMoney } from '@/api/minigames'

const STAKE_CHIPS_MAJOR = [10, 50, 100, 250, 500, 1000] as const

interface StakeControlsProps {
  stakeMajor: number
  minStakeMinor: number
  maxStakeMinor: number
  availableMinor: number
  disabled?: boolean
  onChange: (nextMajor: number) => void
}

export function StakeControls({
  stakeMajor,
  minStakeMinor,
  maxStakeMinor,
  availableMinor,
  disabled = false,
  onChange,
}: StakeControlsProps) {
  const minMajor = Math.max(1, Math.ceil(minStakeMinor / 100))
  const effectiveMaxMinor = Math.max(minStakeMinor, Math.min(maxStakeMinor, availableMinor > 0 ? availableMinor : maxStakeMinor))
  const maxMajor = Math.max(minMajor, Math.floor(effectiveMaxMinor / 100))

  function clampMajor(value: number): number {
    if (!Number.isFinite(value)) return minMajor
    return Math.max(minMajor, Math.min(maxMajor, Math.round(value)))
  }

  return (
    <div className="mg-stake">
      <div className="mg-stake__head">
        <label className="mg-label" htmlFor="mg-stake-input">Ставка (М)</label>
        <span className="mg-stake__avail">
          Доступно: <strong>{formatMinorMoney(availableMinor)}</strong>
        </span>
      </div>

      <div className="mg-stake__input-row">
        <input
          id="mg-stake-input"
          className="mg-input"
          type="number"
          min={minMajor}
          max={maxMajor}
          step={1}
          value={stakeMajor}
          disabled={disabled}
          onChange={(e) => {
            const parsed = Number(e.target.value)
            if (Number.isFinite(parsed)) {
              onChange(Math.max(0, Math.round(parsed)))
            }
          }}
          onBlur={() => onChange(clampMajor(stakeMajor))}
        />
        <button type="button" className="btn btn--sm" disabled={disabled} onClick={() => onChange(minMajor)}>
          Мин
        </button>
        <button type="button" className="btn btn--sm" disabled={disabled} onClick={() => onChange(clampMajor(stakeMajor / 2))}>
          ½
        </button>
        <button type="button" className="btn btn--sm" disabled={disabled} onClick={() => onChange(clampMajor(stakeMajor * 2))}>
          ×2
        </button>
        <button type="button" className="btn btn--sm" disabled={disabled} onClick={() => onChange(maxMajor)}>
          Макс
        </button>
      </div>

      <div className="mg-chips" role="group" aria-label="Быстрый выбор ставки">
        {STAKE_CHIPS_MAJOR.map((chip) => {
          const isActive = stakeMajor === chip
          const exceeds = chip * 100 > availableMinor && availableMinor > 0
          return (
            <button
              key={chip}
              type="button"
              className={`mg-chip${isActive ? ' mg-chip--active' : ''}`}
              disabled={disabled || exceeds}
              onClick={() => onChange(chip)}
            >
              {chip} М
            </button>
          )
        })}
      </div>

      <p className="mg-hint">
        Лимит раунда: {formatMinorMoney(minStakeMinor)} — {formatMinorMoney(maxStakeMinor)}
      </p>
    </div>
  )
}
