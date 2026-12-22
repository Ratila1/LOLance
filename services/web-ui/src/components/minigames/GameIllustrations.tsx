function Sparkle({
  x,
  y,
  size,
  fill,
}: {
  x: number
  y: number
  size: number
  fill: string
}) {
  const s = size
  const i = size * 0.28
  const d = [
    `M ${x} ${y - s}`,
    `Q ${x + i} ${y - i} ${x + s} ${y}`,
    `Q ${x + i} ${y + i} ${x} ${y + s}`,
    `Q ${x - i} ${y + i} ${x - s} ${y}`,
    `Q ${x - i} ${y - i} ${x} ${y - s}`,
    'Z',
  ].join(' ')
  return <path d={d} fill={fill} stroke="#201637" strokeWidth="2.5" strokeLinejoin="round" />
}

export function RouletteArt() {
  const numbers = [0, 3, 26, 30, 11, 7, 20, 4, 17, 6, 2, 25, 19]
  const step = 360 / numbers.length
  return (
    <svg className="mg-art-svg" viewBox="0 0 320 190" aria-hidden="true">
      <defs>
        <pattern id="mg-dots-pink" width="12" height="12" patternUnits="userSpaceOnUse">
          <circle cx="3" cy="3" r="1.7" fill="#f7a8cc" />
        </pattern>
      </defs>
      <rect width="320" height="190" fill="#ffd8ea" />
      <rect width="320" height="190" fill="url(#mg-dots-pink)" />
      {/* Sunburst rays */}
      <g opacity="0.28" fill="#fffdf5">
        <polygon points="160,95 60,0 115,0" />
        <polygon points="160,95 205,0 260,0" />
        <polygon points="160,95 320,40 320,90" />
        <polygon points="160,95 320,145 270,190" />
        <polygon points="160,95 190,190 130,190" />
        <polygon points="160,95 50,190 0,140" />
        <polygon points="160,95 0,90 0,40" />
      </g>

      <Sparkle x={42} y={96} size={18} fill="#eaff61" />
      <Sparkle x={262} y={56} size={13} fill="#fffdf5" />
      <Sparkle x={268} y={134} size={22} fill="#fffdf5" />
      <Sparkle x={62} y={150} size={10} fill="#fffdf5" />

      {/* Outer wheel */}
      <circle cx="160" cy="98" r="76" fill="#201637" />
      <circle cx="160" cy="98" r="71" fill="#ff95c2" stroke="#201637" strokeWidth="3" />
      <circle cx="160" cy="98" r="61" fill="#201637" />

      {/* Colored pockets */}
      {numbers.map((num, idx) => {
        const a0 = ((idx * step - step / 2 - 90) * Math.PI) / 180
        const a1 = (((idx + 1) * step - step / 2 - 90) * Math.PI) / 180
        const rOut = 58
        const rIn = 34
        const x1 = 160 + rOut * Math.cos(a0)
        const y1 = 98 + rOut * Math.sin(a0)
        const x2 = 160 + rOut * Math.cos(a1)
        const y2 = 98 + rOut * Math.sin(a1)
        const x3 = 160 + rIn * Math.cos(a1)
        const y3 = 98 + rIn * Math.sin(a1)
        const x4 = 160 + rIn * Math.cos(a0)
        const y4 = 98 + rIn * Math.sin(a0)
        const fill = num === 0 ? '#eaff61' : idx % 2 === 1 ? '#e03e84' : '#201637'
        return (
          <path
            key={num}
            d={`M ${x1.toFixed(1)} ${y1.toFixed(1)} A ${rOut} ${rOut} 0 0 1 ${x2.toFixed(1)} ${y2.toFixed(1)} L ${x3.toFixed(1)} ${y3.toFixed(1)} A ${rIn} ${rIn} 0 0 0 ${x4.toFixed(1)} ${y4.toFixed(1)} Z`}
            fill={fill}
            stroke="#fffdf5"
            strokeWidth="1.2"
          />
        )
      })}

      <circle cx="160" cy="98" r="33" fill="#bca9ff" stroke="#201637" strokeWidth="3" />
      <circle cx="160" cy="98" r="24" fill="#201637" />
      <Sparkle x={160} y={98} size={14} fill="#eaff61" />

      {/* Ball on rim */}
      <circle cx="222" cy="116" r="5" fill="#fffdf5" stroke="#201637" strokeWidth="2" />
      {/* Top pointer */}
      <polygon points="160,36 149,16 171,16" fill="#eaff61" stroke="#201637" strokeWidth="3" strokeLinejoin="round" />
    </svg>
  )
}

export function SlotsArt() {
  return (
    <svg className="mg-art-svg" viewBox="0 0 320 190" aria-hidden="true">
      <defs>
        <pattern id="mg-dots-lav" width="12" height="12" patternUnits="userSpaceOnUse">
          <circle cx="3" cy="3" r="1.7" fill="#c7b8ff" />
        </pattern>
      </defs>
      <rect width="320" height="190" fill="#e6ddff" />
      <rect width="320" height="190" fill="url(#mg-dots-lav)" />

      <Sparkle x={48} y={62} size={19} fill="#eaff61" />
      <Sparkle x={58} y={142} size={12} fill="#fffdf5" />
      <Sparkle x={262} y={118} size={22} fill="#ff95c2" />

      <g transform="translate(154 102) rotate(-6)">
        {/* Lever */}
        <path d="M 86 -10 L 106 -14 L 114 -56" fill="none" stroke="#201637" strokeWidth="6" strokeLinecap="round" strokeLinejoin="round" />
        <circle cx="115" cy="-60" r="10" fill="#eaff61" stroke="#201637" strokeWidth="3.5" />

        {/* Hard shadow */}
        <rect x="-78" y="-44" width="164" height="106" fill="#201637" transform="translate(6 6)" />
        {/* Top marquee */}
        <rect x="-56" y="-66" width="120" height="22" fill="#eaff61" stroke="#201637" strokeWidth="3.5" />
        {/* Main body */}
        <rect x="-78" y="-44" width="164" height="106" fill="#ff95c2" stroke="#201637" strokeWidth="3.5" />

        {/* Three windows */}
        {[-62, -16, 30].map((x) => (
          <g key={x}>
            <rect x={x} y="-26" width="40" height="58" fill="#fffdf5" stroke="#201637" strokeWidth="3" />
            <text
              x={x + 20}
              y={14}
              fill="#201637"
              fontFamily="var(--font-display)"
              fontSize="28"
              fontWeight="900"
              textAnchor="middle"
            >
              7
            </text>
          </g>
        ))}

        {/* Coin slot line */}
        <rect x="-32" y="44" width="72" height="5" fill="#201637" />
      </g>
    </svg>
  )
}

export function UpgraderArt() {
  return (
    <svg className="mg-art-svg" viewBox="0 0 320 190" aria-hidden="true">
      <defs>
        <pattern id="mg-dots-lime" width="12" height="12" patternUnits="userSpaceOnUse">
          <circle cx="3" cy="3" r="1.7" fill="#d0ea42" />
        </pattern>
      </defs>
      <rect width="320" height="190" fill="#f0ff85" />
      <rect width="320" height="190" fill="url(#mg-dots-lime)" />

      <Sparkle x={46} y={76} size={18} fill="#ff95c2" />
      <Sparkle x={52} y={138} size={11} fill="#fffdf5" />
      <Sparkle x={262} y={96} size={22} fill="#fffdf5" />

      {/* Arrow hard shadow */}
      <polygon
        points="146,32 222,42 204,104 190,89 138,176 92,148 148,64"
        fill="#201637"
        transform="translate(7 6)"
      />
      {/* Main lavender arrow */}
      <polygon
        points="146,32 222,42 204,104 190,89 138,176 92,148 148,64"
        fill="#bca9ff"
        stroke="#201637"
        strokeWidth="3.5"
        strokeLinejoin="round"
      />
      {/* Highlight stroke inside arrow */}
      <path d="M 118 148 L 166 72 L 159 50 L 204 56" fill="none" stroke="#fffdf5" strokeWidth="3.5" strokeLinecap="round" strokeLinejoin="round" />

      {/* x3 badge */}
      <g transform="translate(82 40)">
        <rect x="4" y="4" width="60" height="32" fill="#201637" />
        <rect width="60" height="32" fill="#ff95c2" stroke="#201637" strokeWidth="3" />
        <text
          x="30"
          y="22"
          fill="#201637"
          fontFamily="var(--font-display)"
          fontSize="16"
          fontWeight="900"
          textAnchor="middle"
        >
          ×3
        </text>
      </g>
    </svg>
  )
}
