import { useEffect, useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import {
  fetchMemeComments,
  fetchMemeDetail,
  postMemeComment,
  reactToMeme,
  type ForecastDirectionType,
  type MemeApiItem,
  type MemeCommentApiItem,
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
}

export function MemeDetailModal({ meme, isDemo = false, onClose }: MemeDetailModalProps) {
  const { isAuthenticated, user } = useAuth()
  const [detail, setDetail] = useState<MemeDetailApiResponse | null>(null)
  const [comments, setComments] = useState<MemeCommentApiItem[]>([])
  const [loading, setLoading] = useState(!isDemo)
  const [error, setError] = useState<string | null>(null)
  const [authPrompt, setAuthPrompt] = useState<string | null>(null)
  const [commentAuthor, setCommentAuthor] = useState('')
  const [commentText, setCommentText] = useState('')
  const [commentSubmitting, setCommentSubmitting] = useState(false)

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
    Promise.all([
      fetchMemeDetail(meme.id, 12),
      fetchMemeComments(meme.id, 0, 20).catch(() => ({ content: [] as MemeCommentApiItem[] })),
    ])
      .then(([detailRes, commentsRes]) => {
        if (!active) return
        setDetail(detailRes)
        setComments(commentsRes.content)
      })
      .catch((err: unknown) => {
        if (active) setError(err instanceof Error ? err.message : 'Не удалось загрузить детали мема')
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
    }
  }, [meme.id, isDemo])

  const current = detail?.meme ?? meme
  const history = detail?.history ?? []
  const latest = history[0]

  const viewsCount = current.viewsCount ?? latest?.syntheticViews ?? Math.round(current.viralityScore * 18)
  const likesCount = current.likesCount ?? latest?.syntheticReactions ?? Math.round(current.viralityScore * 2.6)
  const repostsCount = current.repostsCount ?? Math.round(likesCount * 0.22)
  const commentsCount = Math.max(current.commentsCount ?? 0, comments.length)
  const forecastScore = current.forecastScore ?? current.viralityScore
  const forecastDirection = current.forecastDirection ?? 'STABLE'

  async function handleReaction(type: 'like' | 'repost') {
    if (type === 'like' && !isAuthenticated) {
      setAuthPrompt('Чтобы ставить лайки, войдите в аккаунт.')
      return
    }
    setAuthPrompt(null)
    if (isDemo) return
    try {
      const updated = await reactToMeme(current.id, type === 'like' ? { likes: 1 } : { reposts: 1 })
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
    } catch {
      // ignore transient error in modal
    }
  }

  async function handleAddComment(e: FormEvent) {
    e.preventDefault()
    if (!isAuthenticated) {
      setAuthPrompt('Чтобы оставлять комментарии, войдите в аккаунт.')
      return
    }
    setAuthPrompt(null)
    if (isDemo || !commentText.trim()) return
    setCommentSubmitting(true)
    try {
      const created = await postMemeComment(
        current.id,
        commentAuthor.trim() || user?.displayName || '@пользователь',
        commentText.trim(),
      )
      setComments((prev) => [created, ...prev])
      setCommentText('')
      setDetail((prev) =>
        prev
          ? {
              ...prev,
              meme: {
                ...prev.meme,
                commentsCount: (prev.meme.commentsCount ?? 0) + 1,
              },
            }
          : prev,
      )
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось отправить комментарий')
    } finally {
      setCommentSubmitting(false)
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
            <span className="tag tag--lavender">{PHASE_LABELS[current.trendPhase]}</span>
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
            <p className="stat-tile__value">{current.viralityScore.toFixed(1)}</p>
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

        {loading && <p className="social-status-banner">Загружаем аналитику и комментарии…</p>}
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

        <div>
          <p className="eyebrow" style={{ marginBottom: 8 }}>Комментарии ({formatInt(commentsCount)})</p>
          {!isDemo && (
            <form className="social-comment-form" onSubmit={handleAddComment}>
              <input
                type="text"
                className="social-comment-form__author"
                placeholder="@ник"
                maxLength={64}
                value={commentAuthor}
                onChange={(e) => setCommentAuthor(e.target.value)}
              />
              <input
                type="text"
                className="social-comment-form__text"
                placeholder="Написать комментарий…"
                maxLength={2000}
                value={commentText}
                onChange={(e) => setCommentText(e.target.value)}
                required
              />
              <button type="submit" className="btn btn--sm btn--primary" disabled={commentSubmitting}>
                {commentSubmitting ? '…' : 'Отправить'}
              </button>
            </form>
          )}

          {comments.length === 0 ? (
            <p style={{ fontSize: '0.85rem', color: 'var(--color-muted)' }}>
              Комментариев пока нет — они появятся после тика планировщика или вашего сообщения.
            </p>
          ) : (
            <ul style={{ display: 'grid', gap: 8 }}>
              {comments.map((c) => (
                <li
                  key={c.id}
                  style={{
                    padding: '10px 12px',
                    border: '1.5px solid var(--color-plum)',
                    background: 'var(--color-cream)',
                  }}
                >
                  <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8, fontSize: '0.75rem' }}>
                    <strong>{c.author}</strong>
                    <span className="col-num" style={{ color: 'var(--color-muted)' }}>
                      {new Date(c.createdAt).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })}
                    </span>
                  </div>
                  <p style={{ marginTop: 4, fontSize: '0.88rem' }}>{c.text}</p>
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </div>
  )
}
