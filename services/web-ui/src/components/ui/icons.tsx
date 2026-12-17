import type { SVGProps } from 'react'

type IconProps = SVGProps<SVGSVGElement>

const base = { viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 2, strokeLinecap: 'square', strokeLinejoin: 'miter', 'aria-hidden': true, focusable: false } as const

export const ArrowRight = (p: IconProps) => (
  <svg {...base} {...p}><path d="M4 12h15M13 6l6 6-6 6" /></svg>
)
export const ArrowUpRight = (p: IconProps) => (
  <svg {...base} strokeWidth={2.4} {...p}><path d="M7 17L17 7M8 7h9v9" /></svg>
)
export const UserIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={1.8} {...p}><circle cx="12" cy="8" r="3.6" /><path d="M5 20c0-4 3-6 7-6s7 2 7 6" /></svg>
)
export const TrendIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={2.2} {...p}><path d="M4 17l5-5 4 4 7-8M15 8h5v5" /></svg>
)
export const MenuIcon = (p: IconProps) => (
  <svg {...base} {...p}><path d="M4 7h16M4 12h16M4 17h16" /></svg>
)
export const CloseIcon = (p: IconProps) => (
  <svg {...base} {...p}><path d="M6 6l12 12M18 6L6 18" /></svg>
)
export const Diamond = (p: IconProps) => (
  <svg viewBox="0 0 12 12" aria-hidden focusable="false" {...p}><path d="M6 0l6 6-6 6-6-6z" fill="currentColor" /></svg>
)
export const Sparkle = (p: IconProps) => (
  <svg viewBox="0 0 12 12" aria-hidden focusable="false" {...p}><path d="M6 0c.4 3.2 2.8 5.6 6 6-3.2.4-5.6 2.8-6 6-.4-3.2-2.8-5.6-6-6 3.2-.4 5.6-2.8 6-6z" fill="currentColor" /></svg>
)

/* Иконки мемов (плитки в таблице рынка) */
export const CapyIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={1.7} strokeLinejoin="round" strokeLinecap="round" {...p}>
    <path d="M3 15c0-3 2-5.5 5-6l1-2.5h3L13 9c4 .3 8 1.6 8 5.5V17H5c-1.2 0-2-.8-2-2z" /><circle cx="16.5" cy="12.5" r=".6" fill="currentColor" />
  </svg>
)
export const CatIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={1.7} strokeLinejoin="round" strokeLinecap="round" {...p}>
    <path d="M5 4l3.5 3h7L19 4v9c0 4-3 7-7 7s-7-3-7-7z" /><circle cx="9.5" cy="12" r=".7" fill="currentColor" /><circle cx="14.5" cy="12" r=".7" fill="currentColor" /><path d="M10.5 15.5c.9.7 2.1.7 3 0" />
  </svg>
)
export const WaitIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={1.7} strokeLinejoin="round" strokeLinecap="round" {...p}>
    <path d="M12 3c-3 0-5 2-5 5 0 2 .8 3.4 2 4.4-3 .8-4 3-4 5.6h14c0-2.6-1-4.8-4-5.6 1.2-1 2-2.400 2-4.400 0-3-2-5-5-5z" />
  </svg>
)
export const BoltIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={1.7} strokeLinejoin="round" strokeLinecap="round" {...p}><path d="M13 3L5 13.500h6L10 21l8-10.500h-6z" /></svg>
)

export const SearchIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={2.2} {...p}><circle cx="10.500" cy="10.500" r="6" /><path d="M15 15l5 5" /></svg>
)
export const StarIcon = (p: IconProps) => (
  <svg viewBox="0 0 12 12" aria-hidden focusable="false" {...p}><path d="M6 .5l1.6 3.700 4 .4-3 2.700.9 3.900L6 9.100 2.500 11.200l.9-3.900-3-2.700 4-.4z" fill="currentColor" /></svg>
)
export const ArrowUp = (p: IconProps) => (
  <svg {...base} strokeWidth={2.4} {...p}><path d="M12 20V5M6 11l6-6 6 6" /></svg>
)
export const ArrowDown = (p: IconProps) => (
  <svg {...base} strokeWidth={2.4} {...p}><path d="M12 4v15M6 13l6 6 6-6" /></svg>
)
export const BellIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={2} {...p}>
    <path d="M18 8a6 6 0 10-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
    <path d="M13.73 21a2 2 0 01-3.46 0" />
  </svg>
)
export const SendIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={2} {...p}>
    <path d="M22 2L11 13" />
    <path d="M22 2L15 22l-4-9-9-4 20-7z" />
  </svg>
)
export const TrashIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={2} {...p}>
    <path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6" />
  </svg>
)
export const ShieldIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={2} {...p}>
    <path d="M12 2l8 4v6c0 5-3.5 9.2-8 10-4.5-.8-8-5-8-10V6l8-4z" />
  </svg>
)
export const RefreshIcon = (p: IconProps) => (
  <svg {...base} strokeWidth={2} {...p}>
    <path d="M21 12a9 9 0 11-2.64-6.36" />
    <path d="M21 3v6h-6" />
  </svg>
)
