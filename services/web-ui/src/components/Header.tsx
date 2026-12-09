import React from 'react'
import { Link } from 'react-router-dom'

export function Header() {
  return (
    <header className="border-b border-[var(--color-plum)] bg-[var(--color-cream)] py-2">
      <div className="max-w-[1440px] mx-auto px-4 flex items-center justify-between">
        <a href="/" className="text-[var(--color-plum)] font-bold text-xl tracking-wider">
          LOLance
        </a>
        <nav>
          <ul className="display-flex gap-6">
            <li>
              <Link to="/" className="hover:text-[var(--color-lime)] transition-colors">Home</Link>
            </li>
            <li>
              <Link to="/features" className="hover:text-[var(--color-lime)] transition-colors">Features</Link>
            </li>
            <li>
              <Link to="/community" className="hover:text-[var(--color-lime)] transition-colors">Community</Link>
            </li>
          </ul>
        </nav>
        <a href="/signup" className="btn btn-primary">
          Get Started
        </a>
      </div>
    </header>
  )
}
