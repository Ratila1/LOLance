interface SparklineProps {
  values: number[]
  direction: 'up' | 'down' | 'flat'
  label?: string
}

/** Мини-график динамики. Пустой ряд показывает нейтральную заглушку, а не фейковый кривой. */
export function Sparkline({ values, direction, label }: SparklineProps) {
  const color = direction === 'down' ? 'var(--color-negative)' : 'var(--color-positive)'

  if (!Array.isArray(values) || values.length < 2 || values.some((v) => !Number.isFinite(v))) {
    return (
      <span
        className="sparkline sparkline--empty"
        role={label ? 'img' : undefined}
        aria-label={label ? `${label}: нет данных` : 'Нет данных для графика'}
        aria-hidden={label ? undefined : true}
        title="Нет данных"
      >
        <span aria-hidden="true">—</span>
      </span>
    )
  }

  const w = 62
  const h = 26
  const min = Math.min(...values)
  const max = Math.max(...values)
  const flat = max === min
  const span = max - min || 1
  const pts = values
    .map((v, i) => {
      const x = (i / (values.length - 1)) * w
      const y = flat ? h / 2 : h - 3 - ((v - min) / span) * (h - 8)
      return `${i ? 'L' : 'M'}${x.toFixed(1)},${y.toFixed(1)}`
    })
    .join(' ')
  return (
    <svg className="sparkline" viewBox={`0 0 ${w} ${h}`} role={label ? 'img' : undefined} aria-label={label} aria-hidden={label ? undefined : true}>
      <line x1="0" x2={w} y1={h - 1} y2={h - 1} stroke={color} strokeOpacity=".25" strokeWidth="1" />
      <path className="sparkline__line" pathLength={1} d={pts} fill="none" stroke={color} strokeWidth="1.7" strokeLinejoin="round" strokeLinecap="round" />
    </svg>
  )
}
