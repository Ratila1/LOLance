import type { ReactNode } from 'react'

interface PageHeroProps {
  label: string
  title: string
  lead?: string
  tone?: 'lavender' | 'pink'
  aside?: ReactNode
}

/** Заголовочная полоса внутренних страниц (биржа, соцсеть, профиль…). */
export function PageHero({ label, title, lead, tone = 'lavender', aside }: PageHeroProps) {
  return (
    <section className={`band band--${tone} page-hero`}>
      <div className="container">
        <div className="section-head">
          <span className="tag tag--mono">{label}</span>
          {aside}
        </div>
        <h1 className="page-hero__title">{title}</h1>
        {lead && <p className="page-hero__lead">{lead}</p>}
      </div>
    </section>
  )
}
