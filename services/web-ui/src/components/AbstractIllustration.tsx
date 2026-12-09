import React from 'react'

export function AbstractIllustration() {
  return (
    <div className="relative w-full h-[400px] bg-no-repeat bg-center overflow-hidden rounded-md border border-[var(--color-plum)] shadow-[var(--shadow-hard)]">
      <div className="absolute inset-0 bg-[var(--color-lime)] opacity-10 blur-none"></div>
      <div className="absolute top-0 right-0 w-48 h-48 bg-[var(--color-pink)] opacity-20 rounded-full blur-none"></div>
      <div className="absolute bottom-0 left-0 w-64 h-64 bg-[var(--color-lavender)] opacity-10 rounded-blur-none"></div>
      <div className="relative w-full h-full flex items-center justify-center">
        <div className="text-[var(--color-plum)] text-4xl font-bold uppercase">
          LOLance
        </div>
      </div>
    </div>
  )
}
