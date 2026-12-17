import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { fetchMemes, reactToMeme, type MemeApiItem } from '@/api/memes'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { MemeDetailModal } from '@/components/social/MemeDetailModal'
import { PublishMemeModal } from '@/components/social/PublishMemeModal'
import { ButtonLink } from '@/components/ui/Button'
import { ArrowRight, SearchIcon } from '@/components/ui/icons'
import { Reveal } from '@/components/ui/Reveal'
import { MEMES } from '@/data/memes'
import { useAuth } from '@/store/AuthContext'
import { changeDirection, formatChange, formatInt } from '@/utils/format'

type FeedTab = 'hot' | 'fresh' | 'following'

const PAGE_SIZE = 9
const FOLLOWING_STORAGE_KEY = 'lolance_social_following'

const DEMO_MEMES: MemeApiItem[] = [
  {
    id: 'demo-capy-monday',
    ticker: 'CAPY',
    title: 'Капибара пережила понедельник',
    description: 'Когда неделя уже началась, а ты всё ещё в режиме энергосбережения.',
    imageUrl: '/images/hero-capybara.webp',
    contentType: 'image/webp',
    fileSizeBytes: null,
    source: 'STARTER',
    sourceChannel: 'капибара_на_чилле',
    viralityScore: 92.4,
    trendPhase: 'PEAK',
    status: 'ACTIVE',
    tags: ['капибара', 'понедельник'],
    createdAt: '2026-12-14T09:00:00Z',
    updatedAt: '2026-12-14T09:00:00Z',
  },
  {
    id: 'demo-cat-price',
    ticker: 'CAT',
    title: 'Кот в шоке узнал цену',
    description: 'Проверил курс один раз. Больше в расписании ничего не было.',
    imageUrl: '/images/meme-cat.webp',
    contentType: 'image/webp',
    fileSizeBytes: null,
    source: 'STARTER',
    sourceChannel: 'кот_в_шоке',
    viralityScore: 78.6,
    trendPhase: 'RISING',
    status: 'ACTIVE',
    tags: ['кот', 'курс'],
    createdAt: '2026-12-14T08:30:00Z',
    updatedAt: '2026-12-14T08:30:00Z',
  },
  {
    id: 'demo-capy-chill',
    ticker: 'CAPY',
    title: 'Капибара не смотрит котировки',
    description: 'В любой непонятной ситуации — принять солнечную ванну.',
    imageUrl: '/images/meme-capybara.webp',
    contentType: 'image/webp',
    fileSizeBytes: null,
    source: 'STARTER',
    sourceChannel: 'капибара_на_чилле',
    viralityScore: 64.2,
    trendPhase: 'STABLE',
    status: 'ACTIVE',
    tags: ['капибара', 'чилл'],
    createdAt: '2026-12-14T07:45:00Z',
    updatedAt: '2026-12-14T07:45:00Z',
  },
]

function formatSourceHandle(meme: MemeApiItem): string {
  const raw = meme.sourceChannel || meme.source.toLowerCase()
  return raw.startsWith('@') ? raw : `@${raw}`
}

function getSourceInitials(meme: MemeApiItem): string {
  const handle = formatSourceHandle(meme).replace('@', '')
  return handle.slice(0, 2).toUpperCase() || 'MM'
}

function estimateReactions(meme: MemeApiItem): number {
  return meme.likesCount ?? Math.max(12, Math.round(meme.viralityScore * 2.6))
}

function estimateComments(meme: MemeApiItem): number {
  return meme.commentsCount ?? Math.max(2, Math.round(meme.viralityScore * 0.2))
}

export default function SocialPage() {
  const { isAuthenticated } = useAuth()
  const [tab, setTab] = useState<FeedTab>('hot')
  const [query, setQuery] = useState('')
  const [memes, setMemes] = useState<MemeApiItem[]>([])
  const [page, setPage] = useState(0)
  const [isLastPage, setIsLastPage] = useState(true)
  const [loading, setLoading] = useState(true)
  const [loadingMore, setLoadingMore] = useState(false)
  const [isDemoMode, setIsDemoMode] = useState(false)
  const [statusMessage, setStatusMessage] = useState<string | null>(null)
  const [authRequiredPrompt, setAuthRequiredPrompt] = useState(false)
  const [selectedMeme, setSelectedMeme] = useState<MemeApiItem | null>(null)
  const [publishOpen, setPublishOpen] = useState(false)
  const loadMoreTriggerRef = useRef<HTMLDivElement | null>(null)
  const [followedSources, setFollowedSources] = useState<string[]>(() => {
    try {
      const saved = localStorage.getItem(FOLLOWING_STORAGE_KEY)
      return saved ? (JSON.parse(saved) as string[]) : ['@капибара_на_чилле']
    } catch {
      return ['@капибара_на_чилле']
    }
  })

  const sortParam = tab === 'fresh' ? 'createdAt,desc' : 'viralityScore,desc'

  const loadPage = useCallback(
    async (targetPage: number, append: boolean, signal?: AbortSignal) => {
      if (append) setLoadingMore(true)
      else setLoading(true)

      try {
        const res = await fetchMemes({
          page: targetPage,
          size: PAGE_SIZE,
          sort: sortParam,
          signal,
        })
        setIsDemoMode(false)
        setStatusMessage(null)
        setMemes((prev) => {
          if (!append) return res.content
          const existingIds = new Set(prev.map((m) => m.id))
          return [...prev, ...res.content.filter((m) => !existingIds.has(m.id))]
        })
        setPage(res.number)
        setIsLastPage(res.last)
      } catch (err: unknown) {
        if (err instanceof DOMException && err.name === 'AbortError') return
        if (!append) {
          setIsDemoMode(true)
          setMemes(DEMO_MEMES)
          setPage(0)
          setIsLastPage(true)
          setStatusMessage('Сервис мемов временно недоступен — показана демо-лента.')
        }
      } finally {
        setLoading(false)
        setLoadingMore(false)
      }
    },
    [sortParam],
  )

  useEffect(() => {
    const controller = new AbortController()
    loadPage(0, false, controller.signal)
    return () => controller.abort()
  }, [loadPage])

  useEffect(() => {
    if (loading || loadingMore || isLastPage || isDemoMode) return
    const target = loadMoreTriggerRef.current
    if (!target || typeof IntersectionObserver === 'undefined') return

    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          loadPage(page + 1, true)
        }
      },
      { rootMargin: '250px 0px' },
    )

    observer.observe(target)
    return () => observer.disconnect()
  }, [loading, loadingMore, isLastPage, isDemoMode, page, loadPage])

  const toggleFollow = (handle: string) => {
    setFollowedSources((prev) => {
      const next = prev.includes(handle) ? prev.filter((item) => item !== handle) : [...prev, handle]
      try {
        localStorage.setItem(FOLLOWING_STORAGE_KEY, JSON.stringify(next))
      } catch {
        // ignore storage errors
      }
      return next
    })
  }

  const handleLike = async (meme: MemeApiItem) => {
    if (!isAuthenticated) {
      setAuthRequiredPrompt(true)
      setStatusMessage('Чтобы ставить лайки и оставлять комментарии, войдите в аккаунт.')
      return
    }
    setAuthRequiredPrompt(false)
    if (isDemoMode) return
    try {
      const updated = await reactToMeme(meme.id, { likes: 1 })
      setMemes((prev) =>
        prev.map((m) =>
          m.id === meme.id
            ? {
                ...m,
                likesCount: updated.likesCount,
                viewsCount: updated.viewsCount,
                repostsCount: updated.repostsCount,
                viralityScore: updated.viralityScore,
                trendPhase: updated.trendPhase,
                forecastScore: updated.forecastScore,
                forecastDirection: updated.forecastDirection,
              }
            : m,
        ),
      )
    } catch {
      setStatusMessage('Не удалось поставить лайк. Попробуйте ещё раз.')
    }
  }

  const filteredMemes = useMemo(() => {
    const q = query.trim().toLowerCase()
    return memes.filter((m) => {
      if (tab === 'following' && !followedSources.includes(formatSourceHandle(m))) {
        return false
      }
      if (!q) return true
      return (
        m.title.toLowerCase().includes(q) ||
        m.ticker.toLowerCase().includes(q) ||
        (m.description?.toLowerCase().includes(q) ?? false) ||
        m.tags.some((tag) => tag.toLowerCase().includes(q))
      )
    })
  }, [memes, query, tab, followedSources])

  const featuredMeme = filteredMemes[0]
  const topRowMemes = filteredMemes.slice(1, 3)
  const restFeedMemes = filteredMemes.slice(3)

  const renderFeedCard = (meme: MemeApiItem) => {
    const handle = formatSourceHandle(meme)
    const isFollowed = followedSources.includes(handle)
    return (
      <article key={meme.id} className="card meme-feed-card">
        <div className="meme-feed-card__head">
          <button
            type="button"
            className="meme-feed-card__source"
            title={isFollowed ? 'Отписаться от источника' : 'Подписаться на источник'}
            onClick={() => toggleFollow(handle)}
            style={{ background: 'none', border: 0, padding: 0, cursor: 'pointer' }}
          >
            <span className="meme-feed-card__avatar">{getSourceInitials(meme)}</span>
            <span>{handle}</span>
          </button>
          <span className="tag tag--lavender">МЕМ · {meme.ticker}</span>
        </div>

        <div className="meme-feed-card__media">
          <img src={meme.imageUrl} alt={meme.title} loading="lazy" />
        </div>

        <h3 className="meme-feed-card__title">{meme.title}</h3>
        {meme.description && (
          <p className="meme-feed-card__desc">{meme.description}</p>
        )}

        <div className="meme-feed-card__foot">
          <div className="meme-meta">
            <button
              type="button"
              className="meme-share-btn"
              style={{ textDecoration: 'none' }}
              onClick={() => handleLike(meme)}
              title="Поставить лайк"
            >
              ♡ {formatInt(estimateReactions(meme))}
            </button>
            <span>◇ {formatInt(estimateComments(meme))}</span>
          </div>
          <button
            type="button"
            className="btn btn--sm"
            onClick={() => setSelectedMeme(meme)}
          >
            Статистика
            <ArrowRight className="btn__icon" />
          </button>
        </div>
      </article>
    )
  }

  const trendingItems = useMemo(() => {
    if (!isDemoMode && memes.length > 0) {
      return [...memes]
        .sort((a, b) => b.viralityScore - a.viralityScore)
        .slice(0, 6)
        .map((m) => ({
          id: m.id,
          name: m.title,
          change: (m.viralityScore - 50) / 4,
          meme: m,
        }))
    }
    return MEMES.map((m) => ({
      id: m.id,
      name: m.name,
      change: m.change24h,
      meme: null as MemeApiItem | null,
    }))
  }, [isDemoMode, memes])

  const avgVirality = useMemo(() => {
    if (memes.length === 0) return 0
    const sum = memes.reduce((acc, m) => acc + m.viralityScore, 0)
    return sum / memes.length
  }, [memes])

  return (
    <>
      <PageHero
        label="Соцсеть / Мемы"
        title="Лента мемов"
        lead="Мемы, которые сообщество обсуждает прямо сейчас."
        tone="pink"
      />
      <Ticker compact />

      <main className="container social-main">
        <div className="social-toolbar">
          <div className="tabs" role="tablist" aria-label="Сортировка ленты мемов">
            <button
              type="button"
              role="tab"
              className="tab"
              aria-selected={tab === 'hot'}
              onClick={() => setTab('hot')}
            >
              Горячее
            </button>
            <button
              type="button"
              role="tab"
              className="tab"
              aria-selected={tab === 'fresh'}
              onClick={() => setTab('fresh')}
            >
              Свежее
            </button>
            <button
              type="button"
              role="tab"
              className="tab"
              aria-selected={tab === 'following'}
              onClick={() => setTab('following')}
            >
              Подписки
            </button>
          </div>

          <label className="social-search">
            <SearchIcon width={16} height={16} />
            <span className="sr-only">Поиск по мемам</span>
            <input
              type="search"
              placeholder="Поиск по мемам"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
            />
          </label>

          <button
            type="button"
            className="btn btn--primary"
            onClick={() => {
              if (!isAuthenticated) {
                setAuthRequiredPrompt(true)
                setStatusMessage('Чтобы опубликовать мем, войдите в аккаунт.')
                return
              }
              setAuthRequiredPrompt(false)
              setPublishOpen(true)
            }}
          >
            + Опубликовать
          </button>
        </div>

        {statusMessage && (
          <div
            className="social-status-banner"
            role="status"
            style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}
          >
            <span>{statusMessage}</span>
            {authRequiredPrompt && (
              <ButtonLink to="/login" size="sm" variant="primary">
                Войти
              </ButtonLink>
            )}
          </div>
        )}

        {loading && memes.length === 0 ? (
          <div className="card">
            <p className="eyebrow">Загрузка</p>
            <p style={{ marginTop: 8 }}>Подгружаем мемы из ленты…</p>
          </div>
        ) : (
          <>
            {featuredMeme ? (
              <Reveal>
                <article className="card card--pink featured-meme">
                  <div className="featured-meme__media">
                    <img src={featuredMeme.imageUrl} alt={featuredMeme.title} />
                  </div>
                  <div className="featured-meme__body">
                    <span className="tag">МЕМ · {featuredMeme.ticker}</span>
                    <h2 className="featured-meme__title">{featuredMeme.title}</h2>
                    {featuredMeme.description && (
                      <p className="featured-meme__desc">{featuredMeme.description}</p>
                    )}
                    <p className="featured-meme__author">{formatSourceHandle(featuredMeme)}</p>
                    <div className="meme-meta">
                      <button
                        type="button"
                        className="meme-share-btn"
                        style={{ textDecoration: 'none' }}
                        onClick={() => handleLike(featuredMeme)}
                        title="Поставить лайк"
                      >
                        ♡ {formatInt(estimateReactions(featuredMeme))}
                      </button>
                      <span>◇ {formatInt(estimateComments(featuredMeme))}</span>
                    </div>
                    <button
                      type="button"
                      className="btn btn--primary"
                      onClick={() => setSelectedMeme(featuredMeme)}
                    >
                      Статистика
                      <ArrowRight className="btn__icon" />
                    </button>
                  </div>
                </article>
              </Reveal>
            ) : (
              <div className="card">
                <h2 className="section-title">Ничего не найдено</h2>
                <p style={{ marginTop: 8, color: 'var(--color-muted)' }}>
                  Попробуйте изменить поисковый запрос или переключить вкладку.
                </p>
              </div>
            )}

            <div className="social-top-row">
              {topRowMemes.map(renderFeedCard)}

              <aside className="card card--pink trending-sidebar" aria-labelledby="trending-title">
                <div>
                  <span className="tag">Сводка / 24 ч</span>
                  <h2 id="trending-title" className="section-title" style={{ marginTop: 10 }}>
                    В тренде
                  </h2>
                </div>

                <ul className="trending-list">
                  {trendingItems.map((item, idx) => {
                    const dir = changeDirection(item.change)
                    return (
                      <li key={item.id} className="trending-list__item">
                        {item.meme ? (
                          <button
                            type="button"
                            className="trending-list__name"
                            title={item.name}
                            onClick={() => setSelectedMeme(item.meme)}
                            style={{ background: 'none', border: 0, padding: 0, textAlign: 'left', cursor: 'pointer' }}
                          >
                            {idx + 1}. {item.name}
                          </button>
                        ) : (
                          <span className="trending-list__name" title={item.name}>
                            {idx + 1}. {item.name}
                          </span>
                        )}
                        <span className={`change change--${dir}`}>{formatChange(item.change)}</span>
                      </li>
                    )
                  })}
                </ul>

                <div className="trending-stats">
                  <div className="stat-tile stat-tile--lime">
                    <p className="stat-tile__label">В ленте</p>
                    <p className="stat-tile__value">{formatInt(memes.length)}</p>
                  </div>
                  <div className="stat-tile">
                    <p className="stat-tile__label">Ср. индекс</p>
                    <p className="stat-tile__value">{avgVirality.toFixed(1)}</p>
                  </div>
                </div>

                <div className="trending-sidebar__cta">
                  <ButtonLink to="/exchange" icon="arrow">
                    К бирже
                  </ButtonLink>
                </div>
              </aside>
            </div>

            {restFeedMemes.length > 0 && (
              <div className="social-cards">
                {restFeedMemes.map(renderFeedCard)}
              </div>
            )}

            {!isLastPage && !isDemoMode && (
              <div
                ref={loadMoreTriggerRef}
                data-testid="social-load-more-sentinel"
                style={{ minHeight: 24, display: 'flex', justifyContent: 'center', padding: '12px 0' }}
              >
                {loadingMore && <span className="social-empty">Загружаем ещё мемы…</span>}
              </div>
            )}
          </>
        )}
      </main>

      {selectedMeme && (
        <MemeDetailModal
          meme={selectedMeme}
          isDemo={isDemoMode}
          onClose={() => setSelectedMeme(null)}
          onMemeUpdated={(updated) => {
            setMemes((prev) =>
              prev.map((m) =>
                m.id === updated.memeId
                  ? {
                      ...m,
                      likesCount: updated.likesCount,
                      viewsCount: updated.viewsCount,
                      repostsCount: updated.repostsCount,
                      commentsCount: updated.commentsCount,
                      viralityScore: updated.viralityScore,
                      trendPhase: updated.trendPhase,
                      forecastScore: updated.forecastScore,
                      forecastDirection: updated.forecastDirection,
                    }
                  : m,
              ),
            )
          }}
        />
      )}

      {publishOpen && (
        <PublishMemeModal
          onClose={() => setPublishOpen(false)}
          onCreated={(created) => {
            setPublishOpen(false)
            setIsDemoMode(false)
            setMemes((prev) => [created, ...prev])
            setStatusMessage(`Мем «${created.title}» опубликован!`)
          }}
        />
      )}
    </>
  )
}
