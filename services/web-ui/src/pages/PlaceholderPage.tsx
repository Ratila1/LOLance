import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { ButtonLink } from '@/components/ui/Button'

interface Props { label: string; title: string; lead: string; tone?: 'lavender' | 'pink' }

/** Заготовка для будущих страниц: уже использует шапку, ticker и карточки дизайн-системы. */
export default function PlaceholderPage({ label, title, lead, tone }: Props) {
  return (
    <>
      <PageHero label={label} title={title} lead={lead} tone={tone} />
      <Ticker compact />
      <div className="container" style={{ paddingBlock: 40 }}>
        <section className="card" style={{ maxWidth: 560 }}>
          <p className="eyebrow">Скоро</p>
          <h2 className="section-title" style={{ marginTop: 8 }}>Страница в разработке</h2>
          <p style={{ marginTop: 10, color: 'var(--color-muted)' }}>Эта страница появится позже. Пока можно вернуться на главную.</p>
          <div style={{ marginTop: 18 }}><ButtonLink to="/" variant="primary" icon="arrow">На главную</ButtonLink></div>
        </section>
      </div>
    </>
  )
}
