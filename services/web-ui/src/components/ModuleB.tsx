import React from 'react'
import { Card, HighlightCard } from './cards'

export function CommunityContentBlock() {
  return (
    <section className="py-12 md:py-16 bg-[var(--color-pink)] border-t border-[var(--color-plum)]">
      <div className="max-w-[1440px] mx-auto px-4">
        <div className="text-center mb-8">
          <span className="inline-block bg-[var(--color-lime)] text-[var(--color-plum)] rounded-md px-3 py-1 text-xs uppercase tracking-wider">02 / COMMUNITY</span>
          <h2 className="mt-4 text-3xl md:text-4xl font-bold text-[var(--color-plum)] uppercase">Join the creative community</h2>
          <p className="mt-2 text-[var(--color-muted)] text-lg">Thousands of artists and creators sharing their work</p>
        </div>
        <HighlightCard>
          <h3 className="text-xl font-bold text-[var(--color-plum)]">Recent activity</h3>
          <p className="mt-2 text-[var(--color-muted)]">
            New uploads, collaborations, and featured projects added daily.
          </p>
        </HighlightCard>
        <Card>
          <h3 className="text-xl font-bold text-[var(--color-plum)]">Share your work</h3>
          <p className="mt-2 text-[var(--color-muted)]">
            Upload your creations and reach a global audience of fellow creatives.
          </p>
          <a href="/signup" className="mt-4 inline-block btn btn-primary">Start Sharing</a>
        </Card>
      </div>
    </section>
  )
}
