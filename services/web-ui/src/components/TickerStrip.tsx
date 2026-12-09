import React from 'react'

export function TickerStrip() {
  return (
    <div className="bg-[var(--color-lime)] py-3 md:py-2">
      <div className="max-w-[1440px] mx-auto px-4 flex items-center gap-6 overflow-x-auto">
        <span className="text-[var(--color-plum)] uppercase text-sm tracking-widest">FEATURED</span>
        <span className="text-[var(--color-plum)] uppercase text-sm tracking-widest mx-4">|</span>
        <span className="text-[var(--color-plum)] uppercase text-sm tracking-widest">COMMUNITY</span>
        <span className="text-[var(--color-plum)] uppercase text-sm tracking-widest mx-4">|</span>
        <span className="text-[var(--color-plum)] uppercase text-sm tracking-widest">MARKET</span>
        <span className="text-[var(--color-plum)] uppercase text-sm tracking-widest mx-4">|</span>
        <span className="text-[var(--color-plum)] uppercase text-sm tracking-widest">24H CHANGE +2.3%</span>
      </div>
    </div>
  )
}
