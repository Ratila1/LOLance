import React from 'react'
import { HeroEyebrow, HeroHeadline, HeroCTAs } from './hero-elements'
import { HalftonePattern, ComicBurst } from './pop-art-elements'

export function HeroSection() {
  return (
    <section className="bg-[var(--color-lavender)] min-h-[60vh] relative hero-visual">
      <HalftonePattern />
      <div className="max-w-[1440px] mx-auto px-4 py-12 relative-z-10">
        <div className="grid lg:grid-cols-[55%_45%] gap-8 items-center">
          <div>
            <HeroEyebrow />
            <HeroHeadline />
            <p className="mt-4 text-[var(--color-muted)] text-lg leading-relaxed">
              The creative work platform for modern teams
            </p>
            <div className="mt-6 grid grid-cols-2 gap-3">
              <HeroCTAs primary />
              <HeroCTAs secondary />
            </div>
          </div>
          <div className="lg:col-span-2">
            <ComicBurst />
          </div>
        </div>
      </div>
    </section>
  )
}
