import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { CardLabel, ExchangeShell, InfoCard, MemeCell, StatTiles } from '@/components/exchange/parts'
import { ButtonLink } from '@/components/ui/Button'
import { ArrowDown, ArrowUp, SearchIcon } from '@/components/ui/icons'
import { Reveal } from '@/components/ui/Reveal'
import { Sparkline } from '@/components/ui/Sparkline'
import { MEMES, MEME_OF_THE_DAY, MEME_IMAGES } from '@/data/memes'
import { changeDirection, formatChange, formatPrice, plural } from '@/utils/format'

export default function MarketPage() {
  const [query, setQuery] = useState('')
  const [mode, setMode] = useState<'all' | 'up' | 'down'>('all')
  const rows = useMemo(() => {
    const q = query.trim().toLowerCase()
    return MEMES.filter((m) => (!q || m.name.toLowerCase().includes(q) || m.ticker.toLowerCase().includes(q)) &&
      (mode === 'all' || (mode === 'up' ? m.change24h > 0 : m.change24h < 0)))
  }, [query, mode])
  const leader = [...MEMES].sort((a, b) => b.change24h - a.change24h)[0]
  const image = MEME_IMAGES.capy!

  return (
    <ExchangeShell label="01 / Биржа" title="Рынок мемов" lead="Следите за котировками и находите мемы, которые обсуждают сейчас.">
      <div className="exchange-grid">
        <div className="stack">
          <Reveal>
            <section className="card" aria-labelledby="quotes-title">
              <CardLabel>01 / Котировки</CardLabel>
              <h2 id="quotes-title" className="section-title card-heading">Все мемы</h2>
              <div className="filters">
                <label className="filter filter--search">
                  <SearchIcon width={12} height={12} /><span className="sr-only">Поиск мема</span>
                  <input type="search" placeholder="Поиск мема" value={query} onChange={(e) => setQuery(e.target.value)} />
                </label>
                <label className="filter"><span className="sr-only">Фильтр по динамике</span>
                  <select value={mode} onChange={(e) => setMode(e.target.value as typeof mode)}>
                    <option value="all">Все мемы</option><option value="up">Растут</option><option value="down">Снижаются</option>
                  </select>
                </label>
                <label className="filter"><span className="sr-only">Период</span>
                  <select defaultValue="24h"><option value="24h">За 24 часа</option></select>
                </label>
              </div>

              <table className="data-table market-table">
                <caption className="sr-only">Котировки мемов (демо)</caption>
                <thead><tr><th scope="col">Мем</th><th scope="col">Цена</th><th scope="col">За 24 ч</th><th scope="col" colSpan={2}>Сигнал</th></tr></thead>
                <tbody>
                  {rows.map((m) => {
                    const dir = changeDirection(m.change24h)
                    return (
                      <tr key={m.id}>
                        <td><Link to={`/exchange/meme/${m.id}`} className="row-link"><MemeCell meme={m} withTicker={false} /><span className="sr-only">{m.name} / {m.ticker}</span></Link></td>
                        <td className="price">{formatPrice(m.price)}</td>
                        <td className={`change change--${dir}`}>{formatChange(m.change24h)}</td>
                        <td className="signal"><span className={`change change--${dir}`}>{dir === 'down' ? <ArrowDown width={11} height={11} /> : <ArrowUp width={11} height={11} />}{dir === 'down' ? 'Снижение' : 'Рост'}</span></td>
                        <td className="col-spark"><Sparkline values={m.series} direction={dir} /></td>
                      </tr>
                    )
                  })}
                  {rows.length === 0 && <tr><td colSpan={5} className="empty">Ничего не найдено. Попробуйте другой запрос.</td></tr>}
                </tbody>
              </table>
              <p className="table-note mono">{rows.length} {plural(rows.length, ['мем', 'мема', 'мемов'])} · Демо-котировки</p>
            </section>
          </Reveal>
          <Reveal delay={80}>
            <StatTiles tiles={[
              { label: 'Мемов на рынке', value: String(MEMES.length), lime: true },
              { label: 'Лидер суток', value: `${leader.ticker} ${formatChange(leader.change24h)}` },
              { label: 'Режим', value: 'Демо' },
            ]} />
          </Reveal>
        </div>

        <div className="stack">
          <InfoCard label="В тренде" icon="star" title="Мем дня" delay={60}>
            <div className="media-frame"><img src={image.src} alt={image.alt} width={1152} height={768} loading="lazy" /></div>
            <p className="aside-name">{MEME_OF_THE_DAY.name} / {MEME_OF_THE_DAY.ticker}</p>
            <p className="aside-meta">{formatPrice(MEME_OF_THE_DAY.price)} · {formatChange(MEME_OF_THE_DAY.change24h)} за сутки</p>
            <div className="aside-action"><ButtonLink to="/exchange/meme/capy" variant="primary" size="md" icon="arrow-up-right">Открыть карточку</ButtonLink></div>
          </InfoCard>
          <InfoCard label="Подсказка" title="Как читать рынок" delay={140}>
            <p className="aside-text">Изменение показывает, как сдвинулась цена за последние 24 часа.</p>
          </InfoCard>
        </div>
      </div>
    </ExchangeShell>
  )
}
