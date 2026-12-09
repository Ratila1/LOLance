import React from 'react'

export function FooterLinks() {
  return (
    <ul className="space-y-2 text-sm opacity-70">
      <li>
        <a href="#" className="hover:text-[var(--color-lime)] transition-colors">Terms</a>
      </li>
      <li>
        <a href="#" className="hover:text-[var(--color-lime)] transition-colors">Privacy</a>
      </li>
      <li>
        <a href="#" className="hover:text-[var(--color-lime)] transition-colors">Contact</a>
      </li>
    </ul>
  )
}
