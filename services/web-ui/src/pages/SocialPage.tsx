import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { fetchMemes, reactToMeme, type MemeAnalyticsApiResponse, type MemeApiItem } from '@/api/memes'
import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { MemeDetailModal } from '@/components/social/MemeDetailModal'
import { PublishMemeModal } from '@/components/social/PublishMemeModal'
import { ButtonLink } from '@/components/ui/Button'
import { ArrowRight, SearchIcon } from '@/components/ui/icons'
import { MemeLightbox } from '@/components/ui/MemeLightbox'
import { MemeStage } from '@/components/ui/MemeStage'
import { Reveal } from '@/components/ui/Reveal'
import { useSlidingIndicator } from '@/components/ui/useSlidingIndicator'
import { MEMES } from '@/data/memes'
import { useAuth } from '@/store/AuthContext'
import { useToast } from '@/store/ToastContext'
import { changeDirection, formatChange, formatInt } from '@/utils/format'
import {
  loadUserReactionIds,
  saveUserReactionIds,
  type UserReactionKind,
} from '@/utils/memeReactions'

type FeedTab = 'hot' | 'fresh' | 'following'

const PAGE_SIZE = 9
const FEED_POLL_INTERVAL_MS = 10_000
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

function estimateReposts(meme: MemeApiItem): number {
  const likes = estimateReactions(meme)
  return meme.repostsCount ?? Math.round(likes * 0.22)
}

function estimateComments(meme: MemeApiItem): number {
  return meme.commentsCount ?? Math.max(2, Math.round(meme.viralityScore * 0.2))
}

export default function SocialPage() {
  const { isAuthenticated, user } = useAuth()
  const { push: toast } = useToast()
  const [tab, setTab] = useState<FeedTab>('hot')
  const tabsIndicator = useSlidingIndicator<HTMLDivElement>([tab])
  const swipeStartRef = useRef<{ id: string; x: number; y: number } | null>(null)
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
  const [lightboxMeme, setLightboxMeme] = useState<{ src: string; alt: string } | null>(null)
  const [publishOpen, setPublishOpen] = useState(false)
  const loadMoreTriggerRef = useRef<HTMLDivElement | null>(null)
  const [likedIds, setLikedIds] = useState<Set<string>>(() =>
    loadUserReactionIds(user?.playerId, 'likes'),
  )
  const [repostedIds, setRepostedIds] = useState<Set<string>>(() =>
    loadUserReactionIds(user?.playerId, 'reposts'),
  )
  const inFlightReactionsRef = useRef<{ likes: Set<string>; reposts: Set<string> }>({
    likes: new Set(),
    reposts: new Set(),
  })
  const pageRef = useRef(0)
  pageRef.current = page
  const isBusyRef = useRef(false)
  isBusyRef.current = loading || loadingMore || isDemoMode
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
    let active = true
    let pollController: AbortController | null = null

    const mergeFreshMeme = (prev: MemeApiItem, fresh: MemeApiItem): MemeApiItem => {
      const likeInFlight = inFlightReactionsRef.current.likes.has(prev.id)
      const repostInFlight = inFlightReactionsRef.current.reposts.has(prev.id)
      return {
        ...prev,
        ...fresh,
        likesCount: likeInFlight ? prev.likesCount : fresh.likesCount,
        repostsCount: repostInFlight ? prev.repostsCount : fresh.repostsCount,
      }
    }

    const refreshMemes = async () => {
      if (isBusyRef.current) return
      if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return

      pollController?.abort()
      const controller = new AbortController()
      pollController = controller

      const maxPage = pageRef.current
      try {
        const pages = await Promise.all(
          Array.from({ length: maxPage + 1 }, (_, idx) =>
            fetchMemes({
              page: idx,
              size: PAGE_SIZE,
              sort: sortParam,
              signal: controller.signal,
            }),
          ),
        )
        if (!active || controller.signal.aborted) return

        const freshById = new Map<string, MemeApiItem>()
        for (const res of pages) {
          for (const item of res.content) {
            freshById.set(item.id, item)
          }
        }
        if (freshById.size === 0) return

        setMemes((prev) =>
          prev.map((m) => {
            const fresh = freshById.get(m.id)
            return fresh ? mergeFreshMeme(m, fresh) : m
          }),
        )
        setSelectedMeme((prev) => {
          if (!prev) return prev
          const fresh = freshById.get(prev.id)
          return fresh ? mergeFreshMeme(prev, fresh) : prev
        })
      } catch {
        // ignore transient background refresh errors
      }
    }

    const intervalId = window.setInterval(() => {
      void refreshMemes()
    }, FEED_POLL_INTERVAL_MS)

    return () => {
      active = false
      pollController?.abort()
      window.clearInterval(intervalId)
    }
  }, [sortParam])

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
      const wasFollowed = prev.includes(handle)
      const next = wasFollowed ? prev.filter((item) => item !== handle) : [...prev, handle]
      try {
        localStorage.setItem(FOLLOWING_STORAGE_KEY, JSON.stringify(next))
      } catch {
        // ignore storage errors
      }
      toast(wasFollowed ? `Вы отписались от ${handle}` : `Подписка на ${handle} оформлена`, {
        tone: wasFollowed ? 'info' : 'success',
      })
      return next
    })
  }

  useEffect(() => {
    setLikedIds(loadUserReactionIds(user?.playerId, 'likes'))
    setRepostedIds(loadUserReactionIds(user?.playerId, 'reposts'))
  }, [user?.playerId])

  const markUserReaction = useCallback(
    (memeId: string, kind: UserReactionKind) => {
      const setter = kind === 'likes' ? setLikedIds : setRepostedIds
      setter((prev) => {
        if (prev.has(memeId)) return prev
        const next = new Set(prev)
        next.add(memeId)
        saveUserReactionIds(user?.playerId, kind, next)
        return next
      })
    },
    [user?.playerId],
  )

  const applyAnalyticsUpdate = useCallback(
    (memeId: string, updated: MemeAnalyticsApiResponse, includeVirality = true) => {
      const mergeAnalytics = (m: MemeApiItem): MemeApiItem => ({
        ...m,
        likesCount: updated.likesCount,
        viewsCount: updated.viewsCount,
        repostsCount: updated.repostsCount,
        commentsCount: updated.commentsCount,
        ...(includeVirality
          ? {
              viralityScore: updated.viralityScore,
              trendPhase: updated.trendPhase,
              forecastScore: updated.forecastScore,
              forecastDirection: updated.forecastDirection,
            }
          : {}),
      })
      setMemes((prev) => prev.map((m) => (m.id === memeId ? mergeAnalytics(m) : m)))
      setSelectedMeme((prev) => (prev && prev.id === memeId ? mergeAnalytics(prev) : prev))
    },
    [],
  )

  const handleReaction = async (meme: MemeApiItem, type: 'like' | 'repost') => {
    if (!isAuthenticated) {
      setAuthRequiredPrompt(true)
      setStatusMessage(
        type === 'like'
          ? 'Чтобы ставить лайки и оставлять комментарии, войдите в аккаунт.'
          : 'Чтобы делать репосты, войдите в аккаунт.',
      )
      return
    }
    setAuthRequiredPrompt(false)
    if (isDemoMode) return

    const kind: UserReactionKind = type === 'like' ? 'likes' : 'reposts'
    const alreadyDone = type === 'like' ? likedIds.has(meme.id) : repostedIds.has(meme.id)
    if (alreadyDone || inFlightReactionsRef.current[kind].has(meme.id)) {
      return
    }

    inFlightReactionsRef.current[kind].add(meme.id)
    try {
      const updated = await reactToMeme(
        meme.id,
        type === 'like' ? { likes: 1 } : { reposts: 1 },
      )
      // Do not overwrite virality/forecast on a single like/repost; those refresh over a time interval.
      applyAnalyticsUpdate(meme.id, updated, false)
      markUserReaction(meme.id, kind)
      if (type === 'repost') {
        try {
          const shareUrl = `${window.location.origin}/exchange/meme/${encodeURIComponent(meme.id)}`
          await navigator.clipboard?.writeText(shareUrl)
        } catch {
          // ignore clipboard errors
        }
        setStatusMessage(`Вы поделились мемом «${meme.title}»!`)
        toast('Ссылка на мем скопирована', { tone: 'success' })
      } else {
        toast('Лайк поставлен', { tone: 'success' })
      }
    } catch {
      setStatusMessage(
        type === 'like'
          ? 'Не удалось поставить лайк. Попробуйте ещё раз.'
          : 'Не удалось сделать репост. Попробуйте ещё раз.',
      )
      toast('Не получилось — попробуйте ещё раз', { tone: 'error' })
    } finally {
      inFlightReactionsRef.current[kind].delete(meme.id)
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

  const featuredMeme = useMemo(() => {
    if (filteredMemes.length === 0) return undefined
    return filteredMemes.reduce((best, cur) =>
      cur.viralityScore > best.viralityScore ? cur : best,
    )
  }, [filteredMemes])
  const remainingMemes = useMemo(
    () => (featuredMeme ? filteredMemes.filter((m) => m.id !== featuredMeme.id) : filteredMemes),
    [filteredMemes, featuredMeme],
  )
  const topRowMemes = remainingMemes.slice(0, 2)
  const restFeedMemes = remainingMemes.slice(2)

  const renderFeedCard = (meme: MemeApiItem) => {
    const handle = formatSourceHandle(meme)
    const isFollowed = followedSources.includes(handle)
    return (
      <article
        key={meme.id}
        className="card meme-feed-card"
        onPointerDown={(event) => {
          if (event.pointerType === 'mouse') return
          swipeStartRef.current = { id: meme.id, x: event.clientX, y: event.clientY }
        }}
        onPointerUp={(event) => {
          const start = swipeStartRef.current
          swipeStartRef.current = null
          if (!start || start.id !== meme.id) return
          const dx = event.clientX - start.x
          const dy = event.clientY - start.y
          if (Math.abs(dx) < 64 || Math.abs(dx) < Math.abs(dy) * 1.5) return
          void handleReaction(meme, dx < 0 ? 'like' : 'repost')
        }}
      >
        <div className="meme-feed-card__head">
          <button
            type="button"
            className="meme-feed-card__source link-reset"
            title={isFollowed ? 'Отписаться от источника' : 'Подписаться на источник'}
            aria-pressed={isFollowed}
            onClick={() => toggleFollow(handle)}
          >
            <span className="meme-feed-card__avatar">{getSourceInitials(meme)}</span>
            <span>{handle}</span>
            {isFollowed && <span className="meme-feed-card__follow-check" aria-hidden="true">✓</span>}
          </button>
          <span className="tag tag--lavender">МЕМ · {meme.ticker}</span>
        </div>

        <div className="meme-feed-card__media">
          <button
            type="button"
            className="meme-media-zoom-btn"
            aria-label={`Открыть мем «${meme.title}» на весь экран`}
            title="Открыть на весь экран"
            onClick={() => setLightboxMeme({ src: meme.imageUrl, alt: meme.title })}
          >
            <MemeStage src={meme.imageUrl} alt={meme.title} loading="lazy" />
          </button>
        </div>

        <h3 className="meme-feed-card__title">{meme.title}</h3>
        {meme.description && (
          <p className="meme-feed-card__desc">{meme.description}</p>
        )}

        <div className="meme-feed-card__foot">
          <div className="meme-meta">
            <button
              type="button"
              className="meme-share-btn no-underline"
              onClick={() => handleReaction(meme, 'like')}
              disabled={likedIds.has(meme.id)}
              aria-pressed={likedIds.has(meme.id)}
              title={likedIds.has(meme.id) ? 'Вы уже поставили лайк' : 'Поставить лайк'}
              data-tooltip={likedIds.has(meme.id) ? 'Вы уже поставили лайк' : 'Поставить лайк'}
            >
              <span className="heart" aria-hidden="true">{likedIds.has(meme.id) ? '♥' : '♡'}</span> {formatInt(estimateReactions(meme))}
            </button>
            <button
              type="button"
              className="meme-share-btn no-underline"
              onClick={() => handleReaction(meme, 'repost')}
              disabled={repostedIds.has(meme.id)}
              aria-pressed={repostedIds.has(meme.id)}
              aria-label={`Поделиться (${formatInt(estimateReposts(meme))})`}
              title={repostedIds.has(meme.id) ? 'Вы уже поделились этим мемом' : 'Поделиться'}
              data-tooltip={repostedIds.has(meme.id) ? 'Вы уже поделились' : 'Поделиться ссылкой'}
            >
              ↗ {formatInt(estimateReposts(meme))}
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
      return memes.toSorted((a, b) => b.viralityScore - a.viralityScore)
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

      <div className="container social-main">
        <div className="social-toolbar">
          <div ref={tabsIndicator.ref} className="tabs tabs--sliding" role="group" aria-label="Сортировка ленты мемов">
            <button
              type="button"
              className="tab"
              aria-pressed={tab === 'hot'}
              onClick={() => setTab('hot')}
            >
              Горячее
            </button>
            <button
              type="button"
              className="tab"
              aria-pressed={tab === 'fresh'}
              onClick={() => setTab('fresh')}
            >
              Свежее
            </button>
            <button
              type="button"
              className="tab"
              aria-pressed={tab === 'following'}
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
          <div className="social-status-banner row-wrap row-between" role="status">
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
            <p className="mt-8">Подгружаем мемы из ленты…</p>
          </div>
        ) : (
          <>
            {featuredMeme ? (
              <Reveal>
                <article className="card card--pink featured-meme">
                  <div className="featured-meme__media">
                    <button
                      type="button"
                      className="meme-media-zoom-btn"
                      aria-label={`Открыть мем «${featuredMeme.title}» на весь экран`}
                      title="Открыть на весь экран"
                      onClick={() =>
                        setLightboxMeme({ src: featuredMeme.imageUrl, alt: featuredMeme.title })
                      }
                    >
                      <MemeStage src={featuredMeme.imageUrl} alt={featuredMeme.title} />
                    </button>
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
                        className="meme-share-btn no-underline"
                        onClick={() => handleReaction(featuredMeme, 'like')}
                        disabled={likedIds.has(featuredMeme.id)}
                        aria-pressed={likedIds.has(featuredMeme.id)}
                        title={likedIds.has(featuredMeme.id) ? 'Вы уже поставили лайк' : 'Поставить лайк'}
                      >
                        {likedIds.has(featuredMeme.id) ? '♥' : '♡'} {formatInt(estimateReactions(featuredMeme))}
                      </button>
                      <button
                        type="button"
                        className="meme-share-btn no-underline"
                        onClick={() => handleReaction(featuredMeme, 'repost')}
                        disabled={repostedIds.has(featuredMeme.id)}
                        aria-pressed={repostedIds.has(featuredMeme.id)}
                        aria-label={`Поделиться (${formatInt(estimateReposts(featuredMeme))})`}
                        title={repostedIds.has(featuredMeme.id) ? 'Вы уже поделились этим мемом' : 'Поделиться'}
                      >
                        ↗ {formatInt(estimateReposts(featuredMeme))}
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
                <p className="text-muted mt-8">
                  Попробуйте изменить поисковый запрос или переключить вкладку.
                </p>
              </div>
            )}

            <div className="social-top-row">
              {topRowMemes.map(renderFeedCard)}

              <aside className="card card--pink trending-sidebar" aria-labelledby="trending-title">
                <div>
                  <span className="tag">Сводка / 24 ч</span>
                  <h2 id="trending-title" className="section-title mt-10">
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
                            className="trending-list__name link-reset link-reset--left"
                            title={item.name}
                            onClick={() => setSelectedMeme(item.meme)}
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
                className="social-load-more"
                data-testid="social-load-more-sentinel"
              >
                {loadingMore && <span className="social-empty">Загружаем ещё мемы…</span>}
              </div>
            )}
          </>
        )}
      </div>

      {selectedMeme && (
        <MemeDetailModal
          meme={selectedMeme}
          isDemo={isDemoMode}
          isLiked={likedIds.has(selectedMeme.id)}
          isReposted={repostedIds.has(selectedMeme.id)}
          onClose={() => setSelectedMeme(null)}
          onReactionRecorded={markUserReaction}
          onMemeUpdated={(updated, includeVirality = true) => {
            applyAnalyticsUpdate(updated.memeId, updated, includeVirality)
          }}
        />
      )}

      {publishOpen && (
        <PublishMemeModal
          onClose={() => setPublishOpen(false)}
          onCreated={(created) => {
            setPublishOpen(false)
            setIsDemoMode(false)
            setMemes((prev) => {
              const next = [created, ...prev]
              return tab === 'fresh'
                ? next
                : next.toSorted((a, b) => b.viralityScore - a.viralityScore)
            })
            setStatusMessage(`Мем «${created.title}» опубликован!`)
          }}
        />
      )}

      {lightboxMeme && (
        <MemeLightbox
          src={lightboxMeme.src}
          alt={lightboxMeme.alt}
          onClose={() => setLightboxMeme(null)}
        />
      )}
    </>
  )
}
