import { useCallback, useEffect, useId, useState } from 'react'
import {
  fetchLeaderboard,
  type LeaderboardEntryDto,
} from '@/api/marketData'
import { formatPrice } from '@/utils/format'

/** Стартовый баланс нового игрока на бирже (exchange.bootstrap.initial-balance-minor). */
export const STARTING_BALANCE_MINOR = 1_000_000

const DEMO_LEADERBOARD: LeaderboardEntryDto[] = [
  { rank: 1, playerId: 'demo-1', displayName: 'CapyTrader', portfolioValueMinor: 1_842_050, cashMinor: 420_000, positionsValueMinor: 1_422_050 },
  { rank: 2, playerId: 'demo-2', displayName: 'MemeWhale', portfolioValueMinor: 1_523_000, cashMinor: 610_000, positionsValueMinor: 913_000 },
  { rank: 3, playerId: 'demo-3', displayName: 'DiamondHands', portfolioValueMinor: 1_287_540, cashMinor: 205_540, positionsValueMinor: 1_082_000 },
  { rank: 4, playerId: 'demo-4', displayName: 'PepeOracle', portfolioValueMinor: 1_131_020, cashMinor: 381_020, positionsValueMinor: 750_000 },
  { rank: 5, playerId: 'demo-5', displayName: 'SatoshiCat', portfolioValueMinor: 1_054_000, cashMinor: 154_000, positionsValueMinor: 900_000 },
]

interface Props {
  isDemo?: boolean
  limit?: number
}

function formatMultiple(portfolioValueMinor: number): string {
  const value = portfolioValueMinor / STARTING_BALANCE_MINOR
  return `${Math.max(0, value).toFixed(2).replace('.', ',')}×`
}

function formatGrowth(portfolioValueMinor: number): string {
  const percent = (portfolioValueMinor / STARTING_BALANCE_MINOR - 1) * 100
  const rounded = Math.abs(percent).toFixed(1).replace('.', ',')
  return `${percent >= 0 ? '+' : '−'}${rounded}%`
}

function initials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean)
  if (parts.length === 0) return '?'
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase()
  return `${parts[0][0]}${parts[1][0]}`.toUpperCase()
}

function formatAsOf(iso: string): string {
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return ''
  return date.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })
}

export function LeaderboardPanel({ isDemo = false, limit = 5 }: Props) {
  const titleId = useId()
  const [entries, setEntries] = useState<LeaderboardEntryDto[]>(isDemo ? DEMO_LEADERBOARD.slice(0, limit) : [])
  const [asOf, setAsOf] = useState<string>('')
  const [loading, setLoading] = useState(!isDemo)
  const [error, setError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  const reload = useCallback(() => setAttempt((value) => value + 1), [])

  useEffect(() => {
    if (isDemo) {
      setEntries(DEMO_LEADERBOARD.slice(0, limit))
      setAsOf('')
      setError(null)
      setLoading(false)
      return
    }
    const controller = new AbortController()
    setLoading(true)
    setError(null)
    fetchLeaderboard(limit, controller.signal)
      .then((board) => {
        if (controller.signal.aborted) return
        setEntries([...board.entries].sort((a, b) => a.rank - b.rank).slice(0, limit))
        setAsOf(board.asOf)
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) return
        setError(err instanceof Error ? err.message : 'Не удалось загрузить рейтинг.')
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false)
      })
    return () => controller.abort()
  }, [attempt, isDemo, limit])

  const top = entries.slice(0, limit)
  const updatedAt = formatAsOf(asOf)

  return (
    <section className="card lb-panel" aria-labelledby={titleId}>
      <div className="section-head lb-panel__head">
        <div>
          <p className="eyebrow">Рейтинг / биржа</p>
          <h2 id={titleId} className="section-title lb-panel__title">Топ трейдеров</h2>
        </div>
        <div className="lb-panel__badges">
          {isDemo && <span className="tag tag--paper">Демо</span>}
          <span className="tag tag--lime">Топ-5</span>
        </div>
      </div>

      {loading ? (
        <div className="lb-list" role="status" aria-busy="true" aria-label="Загрузка рейтинга трейдеров">
          {Array.from({ length: limit }).map((_, index) => (
            <div key={index} className="lb-row lb-row--skeleton">
              <span className="lb-skeleton lb-skeleton--rank" />
              <span className="lb-skeleton lb-skeleton--avatar" />
              <span className="lb-skeleton lb-skeleton--name" />
              <span className="lb-skeleton lb-skeleton--mult" />
            </div>
          ))}
        </div>
      ) : error ? (
        <div className="lb-error" role="alert">
          <p>Рейтинг временно недоступен.</p>
          <button type="button" className="btn btn--sm" onClick={reload}>
            Обновить рейтинг
          </button>
        </div>
      ) : top.length === 0 ? (
        <p className="lb-empty">Пока нет трейдеров с открытыми счетами — станьте первым в топе.</p>
      ) : (
        <ol className="lb-list" aria-label="Топ-5 трейдеров биржи">
          {top.map((entry) => {
            const x = entry.portfolioValueMinor / STARTING_BALANCE_MINOR
            const positive = entry.portfolioValueMinor >= STARTING_BALANCE_MINOR
            return (
              <li key={entry.playerId} className={`lb-row${entry.rank <= 3 ? ` lb-row--top lb-row--top-${entry.rank}` : ''}`}>
                <span className="lb-rank" aria-label={`Место ${entry.rank}`}>
                  {entry.rank}
                </span>
                <span className="lb-avatar" aria-hidden="true">{initials(entry.displayName)}</span>
                <div className="lb-who">
                  <strong className="lb-name">{entry.displayName}</strong>
                  <span className="lb-balance mono">{formatPrice(entry.portfolioValueMinor / 100)}</span>
                </div>
                <span className={`lb-x${positive ? ' is-up' : ' is-down'}`}>
                  <strong>{formatMultiple(entry.portfolioValueMinor)}</strong>
                  <small>{formatGrowth(entry.portfolioValueMinor)}</small>
                </span>
              </li>
            )
          })}
        </ol>
      )}

      <p className="lb-panel__note">
        X — рост портфеля от стартовых {formatPrice(STARTING_BALANCE_MINOR / 100)}
        {updatedAt ? ` · данные на ${updatedAt}` : ''}.
        {!loading && !error && top.length > 0 && !isDemo && (
          <button type="button" className="lb-refresh" onClick={reload} aria-label="Обновить рейтинг">
            ↻
          </button>
        )}
      </p>
    </section>
  )
}
