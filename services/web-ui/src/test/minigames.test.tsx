import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from '@/App'

afterEach(() => {
  localStorage.clear()
  vi.restoreAllMocks()
})

function seedAuth() {
  localStorage.setItem('lolance_auth_token', 'test-jwt-token')
  localStorage.setItem(
    'lolance_auth_user',
    JSON.stringify({
      playerId: 'player-123',
      email: 'user@lolance.ru',
      displayName: 'CapyTrader',
      kind: 'HUMAN',
    }),
  )
}

function mockGraphqlState() {
  return {
    balanceMinor: 500_000,
    reservedMinor: 50_000,
    availableMinor: 450_000,
    treasuryBalanceMinor: 500_000_000,
    config: {
      minStakeMinor: 100,
      maxStakeMinor: 500_000,
      upgraderRtpBps: 9_600,
      upgraderMinMultiplierBps: 12_000,
      upgraderMaxMultiplierBps: 100_000,
      rouletteRedBlackMultiplierBps: 20_000,
      rouletteGreenMultiplierBps: 360_000,
      slotsMaxMultiplierBps: 1_000_000,
    },
    stats: {
      totalRounds: 3,
      wonRounds: 2,
      totalWageredMinor: 15_000,
      totalPayoutMinor: 25_000,
      netProfitMinor: 10_000,
      biggestWinMinor: 15_000,
    },
    recentRounds: [
      {
        roundId: 'r-1',
        gameType: 'ROULETTE',
        stakeMinor: 5_000,
        payoutMinor: 10_000,
        netMinor: 5_000,
        won: true,
        multiplierBps: 20_000,
        selection: 'RED',
        outcomeCode: 'RED:7',
        outcomeDetail: 'number=7;color=RED',
        balanceAfterMinor: 500_000,
        treasuryBalanceAfterMinor: 500_000_000,
        createdAt: '2026-12-22T12:00:00Z',
      },
    ],
  }
}

describe('MiniGames tab in ProfilePage', () => {
  it('opens mini-games tab, switches games, and settles a roulette spin', async () => {
    seedAuth()
    const state = mockGraphqlState()

    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = typeof input === 'string' ? input : input.toString()
      if (url === '/api/me') {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              playerId: 'player-123',
              email: 'user@lolance.ru',
              displayName: 'CapyTrader',
              kind: 'HUMAN',
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } },
          ),
        )
      }
      if (url === '/graphql') {
        const body = JSON.parse(String(init?.body ?? '{}')) as { query?: string }
        const q = body.query ?? ''
        if (q.includes('MiniGameState')) {
          return Promise.resolve(
            new Response(JSON.stringify({ data: { miniGameState: state } }), {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            }),
          )
        }
        if (q.includes('PlayRoulette')) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                data: {
                  playRoulette: {
                    roundId: 'r-2',
                    gameType: 'ROULETTE',
                    stakeMinor: 5_000,
                    payoutMinor: 10_000,
                    netMinor: 5_000,
                    won: true,
                    multiplierBps: 20_000,
                    selection: 'RED',
                    outcomeCode: 'RED:19',
                    outcomeDetail: 'number=19;color=RED',
                    balanceAfterMinor: 505_000,
                    treasuryBalanceAfterMinor: 499_995_000,
                    createdAt: '2026-12-22T12:01:00Z',
                  },
                },
              }),
              { status: 200, headers: { 'Content-Type': 'application/json' } },
            ),
          )
        }
        if (q.includes('instruments')) {
          return Promise.resolve(
            new Response(JSON.stringify({ data: { instruments: [] } }), {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            }),
          )
        }
        return Promise.resolve(
          new Response(JSON.stringify({ data: {} }), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          }),
        )
      }
      return Promise.resolve(new Response('{}', { status: 404 }))
    })

    render(
      <MemoryRouter initialEntries={['/profile?tab=minigames']}>
        <App />
      </MemoryRouter>,
    )

    expect(await screen.findByRole('heading', { name: 'ВЫБЕРИ ИГРУ' })).toBeInTheDocument()
    expect(screen.getByText('03 РЕЖИМА')).toBeInTheDocument()
    expect(screen.getByText('RED:7')).toBeInTheDocument()

    // Enter Roulette from the poster menu
    await userEvent.click(screen.getByRole('button', { name: /Крутить рулетку/ }))
    expect(screen.getByRole('heading', { name: 'Колесо фортуны' })).toBeInTheDocument()

    // Switch to Upgrader and verify wheel UI
    const gameSwitcher = within(screen.getByRole('group', { name: 'Переключение игры' }))
    await userEvent.click(gameSwitcher.getByRole('button', { name: 'Апгрейдер' }))
    expect(gameSwitcher.getByRole('button', { name: 'Апгрейдер' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('heading', { name: 'Апгрейдер' })).toBeInTheDocument()
    expect(screen.getByText('48.0%')).toBeInTheDocument()

    // Switch to Slots and verify paytable
    await userEvent.click(gameSwitcher.getByRole('button', { name: 'Слоты' }))
    expect(screen.getByRole('heading', { name: 'Слоты 777' })).toBeInTheDocument()
    expect(screen.getAllByText('Джекпот 777').length).toBeGreaterThanOrEqual(2)

    // Back to lobby and re-enter Roulette, then place a bet
    await userEvent.click(screen.getByRole('button', { name: '← К выбору игры' }))
    expect(screen.getByRole('heading', { name: 'ВЫБЕРИ ИГРУ' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /Крутить рулетку/ }))
    await userEvent.click(screen.getByRole('button', { name: /Поставить/ }))

    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledWith(
        '/graphql',
        expect.objectContaining({
          body: expect.stringContaining('PlayRoulette'),
        }),
      )
    })
  })
})
