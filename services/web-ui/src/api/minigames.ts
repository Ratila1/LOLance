import { graphqlRequest } from './graphql'

export type MiniGameType = 'ROULETTE' | 'UPGRADER' | 'SLOTS'
export type RouletteColor = 'RED' | 'BLACK' | 'GREEN'
export type SlotSymbol = 'CHERRY' | 'LEMON' | 'BELL' | 'STAR' | 'DIAMOND' | 'SEVEN'

export interface MiniGameConfigDto {
  minStakeMinor: number
  maxStakeMinor: number
  upgraderRtpBps: number
  upgraderMinMultiplierBps: number
  upgraderMaxMultiplierBps: number
  rouletteRedBlackMultiplierBps: number
  rouletteGreenMultiplierBps: number
  slotsMaxMultiplierBps: number
}

export interface MiniGameStatsDto {
  totalRounds: number
  wonRounds: number
  totalWageredMinor: number
  totalPayoutMinor: number
  netProfitMinor: number
  biggestWinMinor: number
}

export interface MiniGameRoundDto {
  roundId: string
  gameType: MiniGameType
  stakeMinor: number
  payoutMinor: number
  netMinor: number
  won: boolean
  multiplierBps: number
  selection: string
  outcomeCode: string
  outcomeDetail: string
  balanceAfterMinor: number
  treasuryBalanceAfterMinor: number
  createdAt: string
}

export interface MiniGameStateDto {
  balanceMinor: number
  reservedMinor: number
  availableMinor: number
  treasuryBalanceMinor: number
  config: MiniGameConfigDto
  stats: MiniGameStatsDto
  recentRounds: MiniGameRoundDto[]
}

const ROUND_FIELDS = `
  roundId
  gameType
  stakeMinor
  payoutMinor
  netMinor
  won
  multiplierBps
  selection
  outcomeCode
  outcomeDetail
  balanceAfterMinor
  treasuryBalanceAfterMinor
  createdAt
`

const STATE_QUERY = `
  query MiniGameState {
    miniGameState {
      balanceMinor
      reservedMinor
      availableMinor
      treasuryBalanceMinor
      config {
        minStakeMinor
        maxStakeMinor
        upgraderRtpBps
        upgraderMinMultiplierBps
        upgraderMaxMultiplierBps
        rouletteRedBlackMultiplierBps
        rouletteGreenMultiplierBps
        slotsMaxMultiplierBps
      }
      stats {
        totalRounds
        wonRounds
        totalWageredMinor
        totalPayoutMinor
        netProfitMinor
        biggestWinMinor
      }
      recentRounds {
        ${ROUND_FIELDS}
      }
    }
  }
`

const HISTORY_QUERY = `
  query MiniGameHistory($gameType: MiniGameType, $limit: Int!) {
    miniGameHistory(gameType: $gameType, limit: $limit) {
      ${ROUND_FIELDS}
    }
  }
`

const PLAY_ROULETTE_MUTATION = `
  mutation PlayRoulette($input: RoulettePlayInput!) {
    playRoulette(input: $input) {
      ${ROUND_FIELDS}
    }
  }
`

const PLAY_UPGRADER_MUTATION = `
  mutation PlayUpgrader($input: UpgraderPlayInput!) {
    playUpgrader(input: $input) {
      ${ROUND_FIELDS}
    }
  }
`

const PLAY_SLOTS_MUTATION = `
  mutation PlaySlots($input: SlotsPlayInput!) {
    playSlots(input: $input) {
      ${ROUND_FIELDS}
    }
  }
`

export function createIdempotencyKey(prefix: string): string {
  const rand =
    typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
      ? crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(16).slice(2)}`
  return `${prefix}-${rand}`.slice(0, 64)
}

export async function fetchMiniGameState(signal?: AbortSignal): Promise<MiniGameStateDto> {
  const data = await graphqlRequest<{ miniGameState: MiniGameStateDto }>(STATE_QUERY, undefined, { signal })
  return data.miniGameState
}

export async function fetchMiniGameHistory(
  gameType?: MiniGameType,
  limit = 30,
  signal?: AbortSignal,
): Promise<MiniGameRoundDto[]> {
  const data = await graphqlRequest<{ miniGameHistory: MiniGameRoundDto[] }>(
    HISTORY_QUERY,
    { gameType: gameType ?? null, limit },
    { signal },
  )
  return data.miniGameHistory
}

export async function playRouletteApi(
  stakeMinor: number,
  color: RouletteColor,
  idempotencyKey = createIdempotencyKey('rl'),
): Promise<MiniGameRoundDto> {
  const data = await graphqlRequest<{ playRoulette: MiniGameRoundDto }>(PLAY_ROULETTE_MUTATION, {
    input: { stakeMinor, color, idempotencyKey },
  })
  return data.playRoulette
}

export async function playUpgraderApi(
  stakeMinor: number,
  targetMultiplierBps: number,
  idempotencyKey = createIdempotencyKey('up'),
): Promise<MiniGameRoundDto> {
  const data = await graphqlRequest<{ playUpgrader: MiniGameRoundDto }>(PLAY_UPGRADER_MUTATION, {
    input: { stakeMinor, targetMultiplierBps, idempotencyKey },
  })
  return data.playUpgrader
}

export async function playSlotsApi(
  stakeMinor: number,
  idempotencyKey = createIdempotencyKey('sl'),
): Promise<MiniGameRoundDto> {
  const data = await graphqlRequest<{ playSlots: MiniGameRoundDto }>(PLAY_SLOTS_MUTATION, {
    input: { stakeMinor, idempotencyKey },
  })
  return data.playSlots
}

export function parseDetailMap(detail: string): Record<string, string> {
  const map: Record<string, string> = {}
  for (const part of detail.split(';')) {
    const idx = part.indexOf('=')
    if (idx > 0) {
      map[part.slice(0, idx).trim()] = part.slice(idx + 1).trim()
    }
  }
  return map
}

export function formatMultiplier(bps: number): string {
  const val = bps / 10_000
  return `${val % 1 === 0 ? val.toFixed(0) : val.toFixed(2).replace(/0+$/, '').replace(/\.$/, '')}×`
}

export function formatMinorMoney(minor: number): string {
  const major = minor / 100
  return `${major.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} М`
}
