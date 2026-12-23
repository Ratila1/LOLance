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
      <div className="container page-pad">
        <section className="card placeholder-card">
          <p className="eyebrow">Скоро</p>
          <h2 className="section-title mt-8">Страница в разработке</h2>
          <p className="placeholder-card__lead">Эта страница появится позже. Пока можно вернуться на главную.</p>
          <div className="mt-18"><ButtonLink to="/" variant="primary" icon="arrow">На главную</ButtonLink></div>
        </section>
      </div>
    </>
  )
}
