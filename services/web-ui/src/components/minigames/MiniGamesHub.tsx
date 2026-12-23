import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import {
  fetchMiniGameHistory,
  fetchMiniGameState,
  formatMinorMoney,
  formatMultiplier,
  type MiniGameRoundDto,
  type MiniGameStateDto,
  type MiniGameType,
} from '@/api/minigames'
import { useAuth } from '@/store/AuthContext'
import { useExchange } from '@/store/ExchangeContext'
import { CasinoBustOverlay } from './CasinoBustOverlay'
import { RouletteArt, SlotsArt, UpgraderArt } from './GameIllustrations'
import { RouletteGame } from './RouletteGame'
import { SlotsGame } from './SlotsGame'
import { UpgraderGame } from './UpgraderGame'
import {
  getWinTier,
  WinCelebrationOverlay,
  type WinCelebrationPayload,
} from './WinCelebrationOverlay'

type GameTab = 'ROULETTE' | 'SLOTS' | 'UPGRADER'
type HistoryFilter = 'ALL' | MiniGameType

const GAME_CARDS: ReadonlyArray<{
  id: GameTab
  indexLabel: string
  tag: string
  title: string
  description: string
  cta: string
  tone: 'pink' | 'lavender' | 'lime'
  renderArt: () => JSX.Element
}> = [
  {
    id: 'ROULETTE',
    indexLabel: 'ИГРА / 01',
    tag: 'КЛАССИКА',
    title: 'Рулетка',
    description: 'Выбери цвет и крути колесо. Куда упадёт шарик?',
    cta: 'Крутить рулетку',
    tone: 'pink',
    renderArt: () => <RouletteArt />,
  },
  {
    id: 'SLOTS',
    indexLabel: 'ИГРА / 02',
    tag: 'ДЖЕКПОТ',
    title: 'Слоты',
    description: 'Три барабана, куча мемов. Собери три одинаковых символа.',
    cta: 'Запустить слоты',
    tone: 'lavender',
    renderArt: () => <SlotsArt />,
  },
  {
    id: 'UPGRADER',
    indexLabel: 'ИГРА / 03',
    tag: 'РИСК × НАГРАДА',
    title: 'Апгрейдер',
    description: 'Выбери множитель. Чем выше награда, тем ниже шанс.',
    cta: 'Сделать апгрейд',
    tone: 'lime',
    renderArt: () => <UpgraderArt />,
  },
]

const HISTORY_GAME_LABEL: Record<MiniGameType, string> = {
  ROULETTE: 'Рулетка',
  UPGRADER: 'Апгрейдер',
  SLOTS: 'Слоты',
}

function formatTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
}

export function MiniGamesHub() {
  const { isAuthenticated } = useAuth()
  const { isDemo, refreshAccount } = useExchange()

  const [activeGame, setActiveGame] = useState<GameTab | null>(null)
  const [historyFilter, setHistoryFilter] = useState<HistoryFilter>('ALL')
  const [stakeMajor, setStakeMajor] = useState(50)
  const [soundEnabled, setSoundEnabled] = useState(true)

  const [gameState, setGameState] = useState<MiniGameStateDto | null>(null)
  const [historyRows, setHistoryRows] = useState<MiniGameRoundDto[]>([])
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [playError, setPlayError] = useState<string | null>(null)
  const [celebration, setCelebration] = useState<WinCelebrationPayload | null>(null)
  const [showBustOverlay, setShowBustOverlay] = useState(false)

  const loadState = useCallback(async () => {
    if (!isAuthenticated || isDemo) return
    setLoading(true)
    setError(null)
    try {
      const next = await fetchMiniGameState()
      setGameState(next)
      setHistoryRows(next.recentRounds)
      const minMajor = Math.max(1, Math.ceil(next.config.minStakeMinor / 100))
      const maxMajor = Math.max(
        minMajor,
        Math.floor(
          Math.min(next.config.maxStakeMinor, Math.max(next.availableMinor, next.config.minStakeMinor)) / 100,
        ),
      )
      setStakeMajor((prev) => Math.max(minMajor, Math.min(maxMajor, prev)))
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить мини-игры.')
    } finally {
      setLoading(false)
    }
  }, [isAuthenticated, isDemo])

  useEffect(() => {
    void loadState()
  }, [loadState])

  useEffect(() => {
    if (!isAuthenticated || isDemo || !gameState) return
    if (historyFilter === 'ALL') {
      setHistoryRows(gameState.recentRounds)
      return
    }
    const controller = new AbortController()
    void fetchMiniGameHistory(historyFilter, 30, controller.signal)
      .then(setHistoryRows)
      .catch(() => {
        setHistoryRows(gameState.recentRounds.filter((r) => r.gameType === historyFilter))
      })
    return () => controller.abort()
  }, [historyFilter, isAuthenticated, isDemo, gameState])

  const handleRoundSettled = useCallback((round: MiniGameRoundDto) => {
    setGameState((prev) => {
      if (!prev) return prev
      const nextRecent = [round, ...prev.recentRounds.filter((r) => r.roundId !== round.roundId)].slice(0, 30)
      const nextAvailable = Math.max(0, round.balanceAfterMinor - prev.reservedMinor)
      return {
        ...prev,
        balanceMinor: round.balanceAfterMinor,
        availableMinor: nextAvailable,
        treasuryBalanceMinor: round.treasuryBalanceAfterMinor,
        stats: {
          totalRounds: prev.stats.totalRounds + 1,
          wonRounds: prev.stats.wonRounds + (round.won ? 1 : 0),
          totalWageredMinor: prev.stats.totalWageredMinor + round.stakeMinor,
          totalPayoutMinor: prev.stats.totalPayoutMinor + round.payoutMinor,
          netProfitMinor: prev.stats.netProfitMinor + round.netMinor,
          biggestWinMinor: Math.max(prev.stats.biggestWinMinor, round.payoutMinor),
        },
        recentRounds: nextRecent,
      }
    })
    void refreshAccount()

    if (round.won && (round.gameType === 'SLOTS' || round.gameType === 'UPGRADER')) {
      setCelebration({
        roundId: round.roundId,
        gameLabel: HISTORY_GAME_LABEL[round.gameType],
        outcomeLabel: round.outcomeCode,
        payoutMinor: round.payoutMinor,
        netMinor: round.netMinor,
        multiplierBps: round.multiplierBps,
        tier: getWinTier(round.multiplierBps, round.outcomeCode),
      })
    } else if (!round.won && round.balanceAfterMinor <= 0) {
      setCelebration(null)
      setShowBustOverlay(true)
    }
  }, [refreshAccount])

  const recentRouletteRounds = useMemo(
    () => (gameState?.recentRounds ?? []).filter((r) => r.gameType === 'ROULETTE'),
    [gameState],
  )

  const winRate = gameState && gameState.stats.totalRounds > 0
    ? ((gameState.stats.wonRounds / gameState.stats.totalRounds) * 100).toFixed(1)
    : '0.0'

  if (!isAuthenticated) {
    return (
      <section className="card card--pink" style={{ maxWidth: 560 }}>
        <span className="tag">Мини игры</span>
        <h2 className="section-title" style={{ marginTop: 12 }}>Нужен вход</h2>
        <p style={{ marginTop: 10 }}>
          Мини-игры работают на настоящий биржевой счёт через банк System Treasury. Войдите, чтобы играть.
        </p>
        <div className="form__actions" style={{ marginTop: 18 }}>
          <Link className="btn btn--primary" to="/login">Войти</Link>
          <Link className="btn" to="/register">Регистрация</Link>
        </div>
      </section>
    )
  }

  if (isDemo) {
    return (
      <section className="card card--lavender" style={{ maxWidth: 640 }}>
        <span className="tag tag--paper">Демо-режим</span>
        <h2 className="section-title" style={{ marginTop: 12 }}>Мини-игры доступны только на реальном счёте</h2>
        <p style={{ marginTop: 10 }}>
          Сейчас биржа открыта в учебном демо-режиме. Отключите демо-режим, чтобы играть на настоящий баланс LOLance против System Treasury.
        </p>
      </section>
    )
  }

  if (loading && !gameState) {
    return (
      <div className="card" role="status" aria-busy="true">
        <p className="eyebrow">01 / Игровой зал</p>
        <h2 className="section-title" style={{ marginTop: 6 }}>Загружаем игровой зал…</h2>
        <div className="mg-skeleton-row" />
      </div>
    )
  }

  if (error && !gameState) {
    return (
      <section className="card card--pink" role="alert">
        <p className="eyebrow">Ошибка</p>
        <h2 className="section-title" style={{ marginTop: 6 }}>Не удалось загрузить мини-игры</h2>
        <p style={{ marginTop: 10 }}>{error}</p>
        <button type="button" className="btn btn--primary" style={{ marginTop: 16 }} onClick={() => void loadState()}>
          Повторить
        </button>
      </section>
    )
  }

  if (!gameState) return null

  return (
    <div className="mg-hub">
      <section className="mg-wallet-bar" aria-label="Баланс и управление">
        <div className="mg-wallet-bar__stats">
          <div className="mg-pill mg-pill--lime">
            <span className="mg-pill__label">Счёт</span>
            <strong className="mono">{formatMinorMoney(gameState.availableMinor)}</strong>
          </div>
          <div className="mg-pill">
            <span className="mg-pill__label">Резерв</span>
            <strong className="mono">{formatMinorMoney(gameState.reservedMinor)}</strong>
          </div>
          <div className="mg-pill">
            <span className="mg-pill__label">System Treasury</span>
            <strong className="mono">{formatMinorMoney(gameState.treasuryBalanceMinor)}</strong>
          </div>
          <div className="mg-pill">
            <span className="mg-pill__label">Профит</span>
            <strong className={`mono ${gameState.stats.netProfitMinor >= 0 ? 'mg-pos' : 'mg-neg'}`}>
              {gameState.stats.netProfitMinor >= 0 ? '+' : ''}
              {formatMinorMoney(gameState.stats.netProfitMinor)}
            </strong>
          </div>
          <div className="mg-pill">
            <span className="mg-pill__label">Винрейт</span>
            <strong className="mono">{gameState.stats.totalRounds} / {winRate}%</strong>
          </div>
        </div>
        <div className="mg-banner__actions">
          <button
            type="button"
            className="btn btn--sm"
            aria-pressed={soundEnabled}
            onClick={() => setSoundEnabled((v) => !v)}
          >
            {soundEnabled ? 'Звук: вкл' : 'Звук: выкл'}
          </button>
          <button type="button" className="btn btn--sm" disabled={loading} onClick={() => void loadState()}>
            {loading ? 'Обновляем…' : 'Обновить счёт'}
          </button>
        </div>
      </section>

      {activeGame === null ? (
        <section className="mg-lobby" aria-label="Игровой зал">
          <div className="mg-lobby__head">
            <div>
              <p className="mg-lobby__eyebrow">01 / ИГРОВОЙ ЗАЛ</p>
              <h2 className="mg-lobby__title">ВЫБЕРИ ИГРУ</h2>
            </div>
            <div className="mg-mode-badge" aria-label="Количество режимов">
              <span className="mg-mode-badge__dot" aria-hidden="true" />
              <span>03 РЕЖИМА</span>
            </div>
          </div>

          <div className="mg-poster-grid">
            {GAME_CARDS.map((card) => (
              <article key={card.id} className="mg-poster-card">
                <div className="mg-poster-card__top">
                  <span className="mg-poster-card__idx">{card.indexLabel}</span>
                  <span className={`mg-poster-tag mg-poster-tag--${card.tone}`}>{card.tag}</span>
                </div>

                <div
                  className="mg-poster-card__art"
                  onClick={() => {
                    setActiveGame(card.id)
                    setPlayError(null)
                  }}
                >
                  {card.renderArt()}
                </div>

                <div className="mg-poster-card__body">
                  <h3 className="mg-poster-card__title">{card.title}</h3>
                  <p className="mg-poster-card__desc">{card.description}</p>
                  <button
                    type="button"
                    className={`mg-poster-btn mg-poster-btn--${card.tone}`}
                    onClick={() => {
                      setActiveGame(card.id)
                      setPlayError(null)
                    }}
                  >
                    <span>{card.cta}</span>
                    <span aria-hidden="true">↗</span>
                  </button>
                </div>
              </article>
            ))}
          </div>
        </section>
      ) : (
        <>
          <nav className="mg-ingame-nav" aria-label="Навигация по мини-играм">
            <button
              type="button"
              className="btn btn--sm"
              onClick={() => {
                setActiveGame(null)
                setPlayError(null)
              }}
            >
              ← К выбору игры
            </button>

            <div className="mg-ingame-tabs" role="tablist" aria-label="Переключение игры">
              {GAME_CARDS.map((card) => {
                const active = activeGame === card.id
                return (
                  <button
                    key={card.id}
                    type="button"
                    role="tab"
                    aria-selected={active}
                    className={`mg-ingame-tab mg-ingame-tab--${card.tone}${active ? ' mg-ingame-tab--active' : ''}`}
                    onClick={() => {
                      setActiveGame(card.id)
                      setPlayError(null)
                    }}
                  >
                    {card.title}
                  </button>
                )
              })}
            </div>
          </nav>

          {playError && (
            <div className="form__error" role="alert">
              {playError}
            </div>
          )}

          {activeGame === 'ROULETTE' && (
            <RouletteGame
              stakeMajor={stakeMajor}
              onStakeChange={setStakeMajor}
              minStakeMinor={gameState.config.minStakeMinor}
              maxStakeMinor={gameState.config.maxStakeMinor}
              availableMinor={gameState.availableMinor}
              redBlackMultBps={gameState.config.rouletteRedBlackMultiplierBps}
              greenMultBps={gameState.config.rouletteGreenMultiplierBps}
              recentRouletteRounds={recentRouletteRounds}
              soundEnabled={soundEnabled}
              onRoundSettled={handleRoundSettled}
              onError={setPlayError}
            />
          )}

          {activeGame === 'SLOTS' && (
            <SlotsGame
              stakeMajor={stakeMajor}
              onStakeChange={setStakeMajor}
              minStakeMinor={gameState.config.minStakeMinor}
              maxStakeMinor={gameState.config.maxStakeMinor}
              availableMinor={gameState.availableMinor}
              soundEnabled={soundEnabled}
              onRoundSettled={handleRoundSettled}
              onError={setPlayError}
            />
          )}

          {activeGame === 'UPGRADER' && (
            <UpgraderGame
              stakeMajor={stakeMajor}
              onStakeChange={setStakeMajor}
              minStakeMinor={gameState.config.minStakeMinor}
              maxStakeMinor={gameState.config.maxStakeMinor}
              availableMinor={gameState.availableMinor}
              rtpBps={gameState.config.upgraderRtpBps}
              minMultiplierBps={gameState.config.upgraderMinMultiplierBps}
              maxMultiplierBps={gameState.config.upgraderMaxMultiplierBps}
              soundEnabled={soundEnabled}
              onRoundSettled={handleRoundSettled}
              onError={setPlayError}
            />
          )}
        </>
      )}

      <section className="card" aria-label="История раундов">
        <div className="section-head" style={{ flexWrap: 'wrap', gap: 12 }}>
          <div>
            <p className="eyebrow">02 / Журнал ставок</p>
            <h3 className="section-title" style={{ marginTop: 4 }}>Последние раунды</h3>
          </div>
          <div className="mg-chips" role="group" aria-label="Фильтр истории">
            {(['ALL', 'ROULETTE', 'SLOTS', 'UPGRADER'] as const).map((f) => (
              <button
                key={f}
                type="button"
                className={`mg-chip${historyFilter === f ? ' mg-chip--active' : ''}`}
                onClick={() => setHistoryFilter(f)}
              >
                {f === 'ALL' ? 'Все' : HISTORY_GAME_LABEL[f]}
              </button>
            ))}
          </div>
        </div>

        {historyRows.length === 0 ? (
          <p className="empty" style={{ marginTop: 14 }}>Раундов пока нет. Сделайте первую ставку!</p>
        ) : (
          <div style={{ overflowX: 'auto', marginTop: 14 }}>
            <table className="data-table">
              <caption className="sr-only">История ставок в мини-играх</caption>
              <thead>
                <tr>
                  <th scope="col">Время</th>
                  <th scope="col">Игра</th>
                  <th scope="col">Ставка</th>
                  <th scope="col">Исход</th>
                  <th scope="col">Множитель</th>
                  <th scope="col">Итог</th>
                  <th scope="col">Баланс</th>
                </tr>
              </thead>
              <tbody>
                {historyRows.map((row) => (
                  <tr key={row.roundId}>
                    <td className="col-num mono">{formatTime(row.createdAt)}</td>
                    <td className="strong">{HISTORY_GAME_LABEL[row.gameType]}</td>
                    <td className="col-num mono">{formatMinorMoney(row.stakeMinor)}</td>
                    <td className="mono">{row.outcomeCode}</td>
                    <td className="col-num mono">{row.won ? formatMultiplier(row.multiplierBps) : '—'}</td>
                    <td className={`col-num mono ${row.netMinor >= 0 ? 'mg-pos' : 'mg-neg'}`}>
                      {row.netMinor >= 0 ? '+' : ''}
                      {formatMinorMoney(row.netMinor)}
                    </td>
                    <td className="col-num mono">{formatMinorMoney(row.balanceAfterMinor)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      {celebration && (
        <WinCelebrationOverlay
          key={celebration.roundId}
          payload={celebration}
          onDone={() => setCelebration(null)}
        />
      )}

      {showBustOverlay && (
        <CasinoBustOverlay onClose={() => setShowBustOverlay(false)} />
      )}
    </div>
  )
}
