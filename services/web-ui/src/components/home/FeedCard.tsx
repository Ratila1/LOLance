import { useEffect, useState } from 'react'
import { fetchMemes } from '@/api/memes'
import { FEED_POSTS, type FeedPost } from '@/data/memes'
import { ButtonLink } from '../ui/Button'

const FEED_POLL_INTERVAL_MS = 10_000

export function FeedCard() {
  const [posts, setPosts] = useState<FeedPost[]>(FEED_POSTS)

  useEffect(() => {
    let active = true
    let controller: AbortController | null = null

    const loadFeed = () => {
      if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return
      controller?.abort()
      const nextController = new AbortController()
      controller = nextController

      fetchMemes({ page: 0, size: 2, sort: 'viralityScore,desc', signal: nextController.signal })
        .then((res) => {
          if (!active || nextController.signal.aborted || res.content.length === 0) return
          setPosts(
            res.content.map((m, idx) => ({
              id: m.id,
              kicker: `Мем · ${m.ticker}`,
              title: m.title,
              text: m.description || `Индекс виральности ${m.viralityScore.toFixed(1)}`,
              reactions: m.likesCount ?? Math.max(12, Math.round(m.viralityScore * 2.6)),
              comments: m.commentsCount ?? Math.max(2, Math.round(m.viralityScore * 0.2)),
              image: m.imageUrl,
              imageAlt: m.title,
              tone: idx % 2 === 1 ? 'pink' : 'paper',
            })),
          )
        })
        .catch(() => {
          // keep current posts / fallback to FEED_POSTS
        })
    }

    loadFeed()
    const intervalId = window.setInterval(loadFeed, FEED_POLL_INTERVAL_MS)

    return () => {
      active = false
      controller?.abort()
      window.clearInterval(intervalId)
    }
  }, [])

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
        {posts.map((p) => (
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
