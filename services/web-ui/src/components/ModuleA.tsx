import React from 'react'
import { Card, HighlightCard, ImageCard } from './cards'

export function PrimaryProductBlock() {
  return (
    <section className="py-12 md:py-16 bg-[var(--color-paper)] border-t border-[var(--color-plum)]">
      <div className="max-w-[1440px] mx-auto px-4">
        <div className="text-center mb-8">
          <span className="inline-block bg-[var(--color-lime)] text-[var(--color-plum)] rounded-md px-3 py-1 text-xs uppercase tracking-wider">01 / WHAT WE DO</span>
          <h2 className="mt-4 text-3xl md:text-4xl font-bold text-[var(--color-plum)] uppercase">Create, share, discover</h2>
          <p className="mt-2 text-[var(--color-muted)] text-lg">A platform for creative professionals to showcase and monetize their work</p>
        </div>
        <Card>
          <h3 className="text-xl font-bold text-[var(--color-plum)]">Portfolio showcase</h3>
          <p className="mt-2 text-[var(--color-muted)]">
            Display your work in beautiful, customizable galleries that highlight your unique style.
          </p>
          <a href="#" className="mt-4 inline-block btn btn-primary">Explore Galleries</a>
        </Card>
        <HighlightCard>
          <h3 className="text-xl font-bold text-[var(--color-plum)]">Featured creators</h3>
          <p className="mt-2 text-[var(--color-muted)]">
            Discover talented artists and creators making an impact on LOLance.
          </p>
        </HighlightCard>
      </div>
    </section>
  )
}
