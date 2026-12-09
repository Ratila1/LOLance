import React from 'react'
import { FooterLinks, FooterCopyright } from './footer-elements'

export function Footer() {
  return (
    <footer className="bg-[var(--color-plum)] py-12 md:py-16">
      <div className="max-w-[1440px] mx-auto px-4">
        <div className="grid grid-cols-2 md:grid-cols-4 gap-8 mb-8">
          <div>
            <a href="/" className="font-bold text-lg text-[var(--color-cream)]">LOLance</a>
            <p className="mt-2 text-sm opacity-70">
              The creative work platform for modern teams
            </p>
          </div>
          <FooterLinks />
          <FooterLinks />
          <FooterLinks />
        </div>
        <FooterCopyright />
      </div>
    </footer>
  )
}
