import React from 'react'

export function Card({
  children,
  highlight,
  className,
}: {
  children: React.ReactNode
  highlight?: boolean
  className?: string
}) {
  const baseClasses = 'rounded-none border-2 border-[var(--color-plum)] shadow-hard py-6 px-8'
  const highlightClasses = highlight
    ? 'bg-[var(--color-lavender)]'
    : 'bg-[var(--color-paper)]'

  return (
    <div className={`${baseClasses} ${highlightClasses} ${className || ''}`}>
      {children}
    </div>
  )
}

export function HighlightCard({
  children,
  className,
}: {
  children: React.ReactNode
  className?: string
}) {
  return (
    <Card highlight className={className}>
      {children}
    </Card>
  )
}

export function ImageCard({
  children,
  className,
}: {
  children: React.ReactNode
  className?: string
}) {
  return (
    <div className="rounded-none border-2 border-[var(--color-plum)] shadow-hard overflow-hidden bg-[var(--color-paper)] relative">
      <div className="h-48 w-full bg-no-repeat bg-center"></div>
      <div className="p-4">
        {children}
      </div>
    </div>
  )
}
