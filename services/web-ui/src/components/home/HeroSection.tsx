import { MEME_OF_THE_DAY } from '@/data/memes'
import { formatChange } from '@/utils/format'
import { ButtonLink } from '../ui/Button'
import { ArrowUpRight, Sparkle } from '../ui/icons'

export function HeroSection() {
  return (
    <section className="band band--lavender hero" aria-labelledby="hero-title">
      <div className="container hero__grid">
        <div>
          <span className="tag rise" style={{ ['--d' as string]: '0ms' }}>Учебная биржа мемов</span>
          <h1 id="hero-title" className="hero__title rise" style={{ ['--d' as string]: '80ms' }}>
            <span>Мемы тоже</span>
            <span>растут!</span>
          </h1>
          <p className="hero__lead rise" style={{ ['--d' as string]: '180ms' }}>
            Следите за курсами мемов на бирже, а в соцсети делитесь находками и обсуждайте тренды.
          </p>
          <div className="hero__ctas rise" style={{ ['--d' as string]: '260ms' }}>
            <ButtonLink to="/exchange" variant="primary" icon="arrow">Открыть биржу</ButtonLink>
            <ButtonLink to="/social">Смотреть ленту</ButtonLink>
          </div>
        </div>

        <figure className="art-frame rise rise--pop" style={{ ['--d' as string]: '200ms' }}>
          <div className="art-frame__inner">
            <img
              src="/images/hero-capybara.webp"
              srcSet="/images/hero-capybara-384.webp 384w, /images/hero-capybara-640.webp 640w, /images/hero-capybara.webp 1152w"
              sizes="(max-width: 900px) 100vw, 640px"
              width={1152}
              height={768}
              alt="Капибара в розовых очках на фоне поп-арт лучей, звёзд и шахматного узора"
              {...{ fetchpriority: 'high' }}
            />
          </div>
          <figcaption className="sticker">
            <span className="sticker__label"><Sparkle />Мем дня</span>
            <span className="sticker__name" style={{ display: 'block' }}>{MEME_OF_THE_DAY.name}</span>
            <span className="sticker__change" style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
              <ArrowUpRight style={{ width: 11, height: 11, transform: 'rotate(-45deg)' }} />{formatChange(MEME_OF_THE_DAY.change24h)}
            </span>
          </figcaption>
        </figure>
      </div>
    </section>
  )
}
