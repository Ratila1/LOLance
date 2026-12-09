import React from 'react'

export function HalftonePattern() {
  return (
    <div className="absolute inset-0 opacity-20 blur-none" />
  )
}

export function ComicBurst() {
  return (
    <div className="absolute -top-2 -right-2 rounded-full bg-[var(--color-lime)] opacity-20 w-16 h-16 flex items-center justify-center text-[var(--color-plum)] text-xs uppercase">
      !
    </div>
  )
}

export function CheckerboardBlock() {
  return (
    <div className="absolute inset-0 bg-[var(--checkerboard-pattern)]"></div>
  )
}