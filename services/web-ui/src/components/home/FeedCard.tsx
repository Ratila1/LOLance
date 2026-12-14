import { FEED_POSTS } from '@/data/memes'
import { ButtonLink } from '../ui/Button'

export function FeedCard() {
  return (
    <section className="card card--pink" aria-labelledby="feed-title">
      <div className="section-head">
        <div>
          <p className="eyebrow">02 / Соцсеть</p>
          <h2 id="feed-title" className="section-title" style={{ marginTop: 6 }}>
            Лента<br />сообщества
          </h2>
        </div>
        <ButtonLink to="/social" size="sm" icon="arrow-up-right">Вся лента</ButtonLink>
      </div>

      <ul className="post-list">
        {FEED_POSTS.map((p) => (
          <li key={p.id}>
            <article className={`post${p.tone === 'pink' ? ' post--pink' : ''}`}>
              <img className="post__thumb" src={p.image} alt={p.imageAlt} width={78} height={78} loading="lazy" />
              <div>
                <p className="post__kicker">{p.kicker}</p>
                <h3 className="post__title">{p.title}</h3>
                <p className="post__text">{p.text}</p>
                <p className="post__meta">{p.reactions} реакций · {p.comments} комментариев</p>
              </div>
            </article>
          </li>
        ))}
      </ul>
    </section>
  )
}
