import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import {
  fetchMemeDetail,
  reactToMeme,
  type ForecastDirectionType,
  type MemeAnalyticsApiResponse,
  type MemeApiItem,
  type MemeDetailApiResponse,
  type TrendPhaseType,
} from '@/api/memes'
import { CloseIcon } from '@/components/ui/icons'
import { MemeLightbox } from '@/components/ui/MemeLightbox'
import { useAuth } from '@/store/AuthContext'
import { formatInt } from '@/utils/format'
import {
  loadUserReactionIds,
  saveUserReactionIds,
  type UserReactionKind,
} from '@/utils/memeReactions'

const PHASE_LABELS: Record<TrendPhaseType, string> = {
  RISING: 'Растёт',
  PEAK: 'Пик',
  COOLING: 'Остывает',
  STABLE: 'Стабильно',
}

const FORECAST_LABELS: Record<ForecastDirectionType, string> = {
  UP: 'Рост ↑',
  DOWN: 'Спад ↓',
  STABLE: 'Стабильно →',
}

const MIN_HISTORY_SPAN_MS = 60_000
const STATS_POLL_INTERVAL_MS = 10_000

function hasStatsTimeInterval(history: { recordedAt: string }[]): boolean {
  if (history.length < 2) return false
  const timestamps = history
    .map((snap) => Date.parse(snap.recordedAt))
    .filter((ts) => !Number.isNaN(ts))
  if (timestamps.length < 2) return false
  const minTs = Math.min(...timestamps)
  const maxTs = Math.max(...timestamps)
  return maxTs - minTs >= MIN_HISTORY_SPAN_MS
}

interface MemeDetailModalProps {
  meme: MemeApiItem
  isDemo?: boolean
  isLiked?: boolean
  isReposted?: boolean
  onClose: () => void
  onMemeUpdated?: (updated: MemeAnalyticsApiResponse, includeVirality?: boolean) => void
  onReactionRecorded?: (memeId: string, kind: UserReactionKind) => void
}

export function MemeDetailModal({
  meme,
  isDemo = false,
  isLiked: isLikedProp,
  isReposted: isRepostedProp,
  onClose,
  onMemeUpdated,
  onReactionRecorded,
}: MemeDetailModalProps) {
  const { isAuthenticated, user } = useAuth()
  const [detail, setDetail] = useState<MemeDetailApiResponse | null>(null)
  const [localStats, setLocalStats] = useState<MemeAnalyticsApiResponse | null>(null)
  const [loading, setLoading] = useState(!isDemo)
  const [error, setError] = useState<string | null>(null)
  const [authPrompt, setAuthPrompt] = useState<string | null>(null)
  const [submittingReaction, setSubmittingReaction] = useState<'like' | 'repost' | null>(null)
  const [lightboxOpen, setLightboxOpen] = useState(false)
  const inFlightReactionRef = useRef(false)
  const [localLiked, setLocalLiked] = useState(() =>
    loadUserReactionIds(user?.playerId, 'likes').has(meme.id),
  )
  const [localReposted, setLocalReposted] = useState(() =>
    loadUserReactionIds(user?.playerId, 'reposts').has(meme.id),
  )

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !lightboxOpen) onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [onClose, lightboxOpen])

  useEffect(() => {
    if (isDemo) return
    let active = true

    const loadDetail = (showSpinner: boolean) => {
      if (!showSpinner) {
        if (inFlightReactionRef.current) return
        if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return
      }
      if (showSpinner) {
        setLoading(true)
        setError(null)
      }
      fetchMemeDetail(meme.id, 12)
        .then((detailRes) => {
          if (!active) return
          if (!showSpinner && inFlightReactionRef.current) return
          setDetail(detailRes)
          setLocalStats(null)
        })
        .catch((err: unknown) => {
          if (active && showSpinner) {
            setError(err instanceof Error ? err.message : 'Не удалось загрузить статистику мема')
          }
        })
        .finally(() => {
          if (active && showSpinner) setLoading(false)
        })
    }

    loadDetail(true)
    const intervalId = window.setInterval(() => loadDetail(false), STATS_POLL_INTERVAL_MS)
    return () => {
      active = false
      window.clearInterval(intervalId)
    }
  }, [meme.id, isDemo])

  const current = detail?.meme ?? meme
  const isLiked = isLikedProp ?? localLiked
  const isReposted = isRepostedProp ?? localReposted
  const history = detail?.history ?? []
  const hasValidInterval = isDemo || hasStatsTimeInterval(history)
  const latest = history[0]

  const viewsCount = localStats?.viewsCount ?? current.viewsCount ?? latest?.syntheticViews ?? Math.round(current.viralityScore * 18)
  const likesCount = localStats?.likesCount ?? current.likesCount ?? latest?.syntheticReactions ?? Math.round(current.viralityScore * 2.6)
  const repostsCount = localStats?.repostsCount ?? current.repostsCount ?? Math.round(likesCount * 0.22)
  const commentsCount = localStats?.commentsCount ?? current.commentsCount ?? 0
  const viralityScore = current.viralityScore
  const trendPhase = current.trendPhase
  const forecastScore = current.forecastScore ?? viralityScore
  const forecastDirection = current.forecastDirection ?? 'STABLE'

  async function handleReaction(type: 'like' | 'repost') {
    if (!isAuthenticated) {
      setAuthPrompt('Чтобы ставить лайки и делать репосты, войдите в аккаунт.')
      return
    }
    if (submittingReaction !== null) return
    if (type === 'like' && isLiked) return
    if (type === 'repost' && isReposted) return

    setAuthPrompt(null)
    setError(null)
    if (isDemo) return

    setSubmittingReaction(type)
    inFlightReactionRef.current = true
    try {
      const updated = await reactToMeme(current.id, type === 'like' ? { likes: 1 } : { reposts: 1 })
      // Only update reaction counters immediately; virality/forecast refresh over a time interval.
      setLocalStats(updated)
      setDetail((prev) =>
        prev
          ? {
              ...prev,
              meme: {
                ...prev.meme,
                viewsCount: updated.viewsCount,
                likesCount: updated.likesCount,
                repostsCount: updated.repostsCount,
                commentsCount: updated.commentsCount,
              },
            }
          : prev,
      )

      const kind: UserReactionKind = type === 'like' ? 'likes' : 'reposts'
      if (type === 'like') setLocalLiked(true)
      else setLocalReposted(true)

      const stored = loadUserReactionIds(user?.playerId, kind)
      stored.add(current.id)
      saveUserReactionIds(user?.playerId, kind, stored)

      onReactionRecorded?.(current.id, kind)
      onMemeUpdated?.(updated, false)
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось отправить реакцию. Попробуйте ещё раз.')
    } finally {
      inFlightReactionRef.current = false
      setSubmittingReaction(null)
    }
  }

  return (
    <div
      className="social-modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-labelledby="meme-detail-title"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose()
      }}
    >
      <div className="social-modal">
        <div className="social-modal__head">
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center' }}>
            <span className="tag">МЕМ · {current.ticker}</span>
            <span className="tag tag--lavender">{PHASE_LABELS[trendPhase]}</span>
            <span className="tag tag--paper">
              Прогноз: {hasValidInterval ? FORECAST_LABELS[forecastDirection] : 'недостаточно данных'}
            </span>
          </div>
          <button
            type="button"
            className="btn btn--sm"
            aria-label="Закрыть окно"
            onClick={onClose}
          >
            <CloseIcon width={14} height={14} />
          </button>
        </div>

        <div className="social-modal__media">
          <button
            type="button"
            className="meme-media-zoom-btn"
            aria-label={`Открыть мем «${current.title}» на весь экран`}
            title="Открыть на весь экран"
            onClick={() => setLightboxOpen(true)}
          >
            <img src={current.imageUrl} alt={current.title} />
          </button>
        </div>

        <div>
          <h2 id="meme-detail-title" className="featured-meme__title">{current.title}</h2>
          {current.description && (
            <p className="featured-meme__desc" style={{ marginTop: 8 }}>{current.description}</p>
          )}
          <p className="featured-meme__author" style={{ marginTop: 8 }}>
            Источник: {current.sourceChannel || current.source}
          </p>
        </div>

        {current.tags.length > 0 && (
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
            {current.tags.map((tag) => (
              <span key={tag} className="tag tag--paper">#{tag}</span>
            ))}
          </div>
        )}

        <div className="social-modal__stats">
          <div className="stat-tile">
            <p className="stat-tile__label">Просмотры</p>
            <p className="stat-tile__value">{formatInt(viewsCount)}</p>
          </div>
          <div className="stat-tile">
            <p className="stat-tile__label">Лайки</p>
            <p className="stat-tile__value">{formatInt(likesCount)}</p>
          </div>
          <div className="stat-tile">
            <p className="stat-tile__label">Репосты</p>
            <p className="stat-tile__value">{formatInt(repostsCount)}</p>
          </div>
          <div className="stat-tile">
            <p className="stat-tile__label">Комментарии</p>
            <p className="stat-tile__value">{formatInt(commentsCount)}</p>
          </div>
          <div className="stat-tile stat-tile--lime">
            <p className="stat-tile__label">Вирусность</p>
            <p className="stat-tile__value">{hasValidInterval ? viralityScore.toFixed(1) : '—'}</p>
          </div>
          <div className="stat-tile stat-tile--lime">
            <p className="stat-tile__label">Прогноз</p>
            <p className="stat-tile__value">{hasValidInterval ? forecastScore.toFixed(1) : '—'}</p>
          </div>
        </div>

        {!isDemo && (
          <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
            <button
              type="button"
              className="btn btn--sm btn--primary"
              disabled={isLiked || submittingReaction !== null}
              aria-pressed={isLiked}
              onClick={() => handleReaction('like')}
            >
              {isLiked ? '♥ Лайк поставлен' : '♡ Лайк'}
            </button>
            <button
              type="button"
              className="btn btn--sm"
              disabled={isReposted || submittingReaction !== null}
              aria-pressed={isReposted}
              onClick={() => handleReaction('repost')}
            >
              {isReposted ? '✓ Репост сделан' : '↗ Репост'}
            </button>
          </div>
        )}

        {authPrompt && (
          <div
            className="social-status-banner"
            role="alert"
            style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}
          >
            <span>{authPrompt}</span>
            <Link to="/login" className="btn btn--sm btn--primary" onClick={onClose}>
              Войти
            </Link>
          </div>
        )}

        {loading && <p className="social-status-banner">Загружаем статистику мема…</p>}
        {error && <p className="social-status-banner">{error}</p>}

        {!loading && !hasValidInterval && (
          <p className="social-status-banner">
            Прогноз и динамика вирусности появляются при наличии временного интервала между начальной и конечной точкой (от 1 мин).
          </p>
        )}

        {!loading && hasValidInterval && history.length > 0 && (
          <div>
            <p className="eyebrow" style={{ marginBottom: 8 }}>История виральности</p>
            <table className="data-table" style={{ width: '100%' }}>
              <thead>
                <tr>
                  <th scope="col">Время</th>
                  <th scope="col">Индекс</th>
                  <th scope="col">Скорость</th>
                  <th scope="col">Фаза</th>
                </tr>
              </thead>
              <tbody>
                {history.slice(0, 6).map((snap) => (
                  <tr key={snap.id}>
                    <td className="col-num">
                      {new Date(snap.recordedAt).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })}
                    </td>
                    <td className="col-num">{snap.viralityScore.toFixed(1)}</td>
                    <td className="col-num">{snap.velocity >= 0 ? `+${snap.velocity.toFixed(2)}` : snap.velocity.toFixed(2)}</td>
                    <td>{PHASE_LABELS[snap.phase]}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {lightboxOpen && (
        <MemeLightbox
          src={current.imageUrl}
          alt={current.title}
          onClose={() => setLightboxOpen(false)}
        />
      )}
    </div>
  )
}
