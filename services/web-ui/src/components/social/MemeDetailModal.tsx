import { useEffect, useState } from 'react'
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
import { useAuth } from '@/store/AuthContext'
import { formatInt } from '@/utils/format'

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

interface MemeDetailModalProps {
  meme: MemeApiItem
  isDemo?: boolean
  onClose: () => void
  onMemeUpdated?: (updated: MemeAnalyticsApiResponse) => void
}

export function MemeDetailModal({ meme, isDemo = false, onClose, onMemeUpdated }: MemeDetailModalProps) {
  const { isAuthenticated } = useAuth()
  const [detail, setDetail] = useState<MemeDetailApiResponse | null>(null)
  const [localStats, setLocalStats] = useState<MemeAnalyticsApiResponse | null>(null)
  const [loading, setLoading] = useState(!isDemo)
  const [error, setError] = useState<string | null>(null)
  const [authPrompt, setAuthPrompt] = useState<string | null>(null)

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [onClose])

  useEffect(() => {
    if (isDemo) return
    let active = true
    setLoading(true)
    setError(null)
    fetchMemeDetail(meme.id, 12)
      .then((detailRes) => {
        if (!active) return
        setDetail(detailRes)
      })
      .catch((err: unknown) => {
        if (active) setError(err instanceof Error ? err.message : 'Не удалось загрузить статистику мема')
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
    }
  }, [meme.id, isDemo])

  const current = detail?.meme ?? meme
  const history = localStats?.history ?? detail?.history ?? []
  const latest = history[0]

  const viewsCount = localStats?.viewsCount ?? current.viewsCount ?? latest?.syntheticViews ?? Math.round(current.viralityScore * 18)
  const likesCount = localStats?.likesCount ?? current.likesCount ?? latest?.syntheticReactions ?? Math.round(current.viralityScore * 2.6)
  const repostsCount = localStats?.repostsCount ?? current.repostsCount ?? Math.round(likesCount * 0.22)
  const commentsCount = localStats?.commentsCount ?? current.commentsCount ?? 0
  const viralityScore = localStats?.viralityScore ?? current.viralityScore
  const trendPhase = localStats?.trendPhase ?? current.trendPhase
  const forecastScore = localStats?.forecastScore ?? current.forecastScore ?? viralityScore
  const forecastDirection = localStats?.forecastDirection ?? current.forecastDirection ?? 'STABLE'

  async function handleReaction(type: 'like' | 'repost') {
    if (!isAuthenticated) {
      setAuthPrompt('Чтобы ставить лайки и делать репосты, войдите в аккаунт.')
      return
    }
    setAuthPrompt(null)
    setError(null)
    if (isDemo) return
    try {
      const updated = await reactToMeme(current.id, type === 'like' ? { likes: 1 } : { reposts: 1 })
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
                viralityScore: updated.viralityScore,
                trendPhase: updated.trendPhase,
                forecastScore: updated.forecastScore,
                forecastDirection: updated.forecastDirection,
              },
            }
          : prev,
      )
      onMemeUpdated?.(updated)
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось отправить реакцию. Попробуйте ещё раз.')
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
            <span className="tag tag--paper">Прогноз: {FORECAST_LABELS[forecastDirection]}</span>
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
          <img src={current.imageUrl} alt={current.title} />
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
            <p className="stat-tile__value">{viralityScore.toFixed(1)}</p>
          </div>
          <div className="stat-tile stat-tile--lime">
            <p className="stat-tile__label">Прогноз</p>
            <p className="stat-tile__value">{forecastScore.toFixed(1)}</p>
          </div>
        </div>

        {!isDemo && (
          <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
            <button type="button" className="btn btn--sm btn--primary" onClick={() => handleReaction('like')}>
              ♡ Лайк
            </button>
            <button type="button" className="btn btn--sm" onClick={() => handleReaction('repost')}>
              ↗ Репост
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

        {!loading && history.length > 0 && (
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
    </div>
  )
}
