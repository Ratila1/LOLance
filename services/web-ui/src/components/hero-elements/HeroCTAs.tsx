import React from 'react'

export function HeroCTAs({ secondary }: { secondary?: boolean }) {
  const className = secondary
    ? 'btn-secondary'
    : 'btn-primary'

  return (
    <button className={className}>
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" className="mr-2">
        <path d="M5 12h14M12 5l7 7-7 7" />
      </svg>
      Get Started
    </button>
  )
}
