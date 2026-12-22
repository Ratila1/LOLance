import { useState, type ReactNode } from 'react'
import { NavLink, useLocation, useNavigate } from 'react-router-dom'
import { Diamond, StarIcon } from '../ui/icons'
import { PageHero } from '../layout/PageHero'
import { Ticker } from '../layout/Ticker'
import { Reveal } from '../ui/Reveal'
import { MemeTile } from '../ui/MemeTile'
import { MemePickerModal } from './MemePickerModal'
import { useExchange } from '@/store/ExchangeContext'

/** Вкладки раздела «Биржа». «Карточка мема» открывает пикер, а не уводит на фиксированный мем. */
export function ExchangeTabs({ onOpenMeme }: { onOpenMeme: () => void }) {
  const location = useLocation()
  const onMeme = location.pathname === '/exchange/meme' || location.pathname.startsWith('/exchange/meme/')
  const items = [
    { to: '/exchange', label: 'Рынок', end: true },
    { to: '/exchange/meme', label: 'Карточка мема', manual: true },
    { to: '/exchange/trade', label: 'Торговля', end: true },
    { to: '/exchange/portfolio', label: 'Портфель', end: true },
    { to: '/exchange/orders', label: 'Заявки', end: true },
    { to: '/exchange/history', label: 'История', end: true },
  ]
  return (
    <nav aria-label="Разделы биржи" className="tabs exchange-tabs">
      {items.map((t) =>
        'manual' in t ? (
          <button
            key={t.to}
            type="button"
            className="tab"
            aria-current={onMeme ? 'page' : undefined}
            onClick={onOpenMeme}
          >
            {t.label}
          </button>
        ) : (
          <NavLink key={t.to} to={t.to} end={t.end} className="tab">{t.label}</NavLink>
        ),
      )}
    </nav>
  )
}

interface ShellProps { label: string; title: string; lead: string; tone?: 'lavender' | 'pink'; children: ReactNode }

/** Общий каркас страниц биржи: полоса-заголовок, табло, вкладки и пикер мема. */
export function ExchangeShell({ label, title, lead, tone = 'lavender', children }: ShellProps) {
  const { isDemo } = useExchange()
  const navigate = useNavigate()
  const [pickerOpen, setPickerOpen] = useState(false)
  return (
    <>
      <PageHero label={label} title={title} lead={lead} tone={tone} />
      <Ticker compact />
      <div className="container exchange-body">
        <ExchangeTabs onOpenMeme={() => setPickerOpen(true)} />
        {children}
      </div>
      <MemePickerModal
        open={pickerOpen}
        onClose={() => setPickerOpen(false)}
        onSelect={(instrument) => {
          setPickerOpen(false)
          navigate(`/exchange/meme/${instrument.id}`)
        }}
      />
    </>
  )
}

interface InfoProps {
  label: string
  icon?: 'diamond' | 'star'
  title: string
  tone?: 'pink' | 'lavender' | 'lime'
  delay?: number
  children?: ReactNode
}
/** Боковая карточка («Подсказка», «Сводка»…). */
export function InfoCard({ label, icon = 'diamond', title, tone = 'pink', delay = 0, children }: InfoProps) {
  return (
    <Reveal delay={delay}>
      <section className={`card card--${tone}`}>
        <span className="tag tag--paper tag--mono">{icon === 'star' ? <StarIcon width={10} height={10} /> : <Diamond width={9} height={9} />}{label}</span>
        <h2 className="info-title">{title}</h2>
        {children}
      </section>
    </Reveal>
  )
}

export interface Tile { label: string; value: string; lime?: boolean }
export function StatTiles({ tiles }: { tiles: Tile[] }) {
  return (
    <div className="tiles">
      {tiles.map((t) => (
        <div key={t.label} className={`stat-tile${t.lime ? ' stat-tile--lime' : ''}`}>
          <p className="stat-tile__label">{t.label}</p>
          <p className="stat-tile__value">{t.value}</p>
        </div>
      ))}
    </div>
  )
}

export function MemeCell({
  meme,
  withTicker = true,
}: {
  meme: { id: string; name: string; ticker: string; imageUrl?: string }
  withTicker?: boolean
}) {
  return (
    <div className="meme-cell">
      <MemeTile id={meme.id} imageUrl={meme.imageUrl} />
      <div>
        <div className="meme-name">{meme.name}</div>
        {withTicker && <div className="meme-ticker">{meme.ticker}</div>}
      </div>
    </div>
  )
}

export function CardLabel({ children }: { children: ReactNode }) {
  return <span className="tag tag--mono tag--lavender">{children}</span>
}
