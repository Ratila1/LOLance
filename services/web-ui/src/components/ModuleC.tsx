import React from 'react'
import { Card, ImageCard } from './cards'

export function FeatureGrid() {
  return (
    <section className="py-12 md:py-16 bg-[var(--color-paper)] border-t border-[var(--color-plum)]">
      <div className="max-w-[1440px] mx-auto px-4">
        <div className="text-center mb-8">
          <span className="inline-block bg-[var(--color-lime)] text-[var(--color-plum)] rounded-md px-3 py-1 text-xs uppercase tracking-wider">03 / FEATURES</span>
          <h2 className="mt-4 text-3xl md:text-4xl font-bold text-[var(--color-plum)] uppercase">Powerful features for creators</h2>
        </div>
        <div className="grid grid-cols-3 gap-6 md:grid-cols-2">
          <Card>
            <h3 className="text-xl font-bold text-[var(--color-plum)]">Portfolio galleries</h3>
            <p className="mt-2 text-[var(--color-muted)]">
              Beautiful, customizable galleries for showcasing your work.
            </p>
          </Card>
          <Card highlight>
            <h3 className="text-xl font-bold text-[var(--color-plum)]">Monetization</h3>
            <p className="mt-2 text-[var(--color-muted)]">
              Earn from your creations through flexible payment options.
            </p>
          </Card>
          <Card>
            <h3 className="text-xl font-bold text-[var(--color-plum)]">Community tools</h3>
            <p className="mt-2 text-[var(--color-muted)]">
              Connect and collaborate with other creators.
            </p>
          </Card>
          <ImageCard>
            <h3 className="text-xl font-bold text-[var(--color-plum)]">Instant preview</h3>
            <p className="mt-2 text-[var(--color-muted)]">
              See your work displayed exactly how it will appear to others.
            </p>
          </ImageCard>
        </div>
      </div>
    </section>
  )
}
