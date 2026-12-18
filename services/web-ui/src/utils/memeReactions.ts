export type UserReactionKind = 'likes' | 'reposts'

const STORAGE_PREFIX = 'lolance_meme_reactions'

function storageKey(playerId: string, kind: UserReactionKind): string {
  return `${STORAGE_PREFIX}:${playerId}:${kind}`
}

export function loadUserReactionIds(playerId: string | undefined, kind: UserReactionKind): Set<string> {
  if (!playerId) return new Set()
  try {
    const raw = localStorage.getItem(storageKey(playerId, kind))
    if (!raw) return new Set()
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return new Set()
    return new Set(parsed.filter((item): item is string => typeof item === 'string'))
  } catch {
    return new Set()
  }
}

export function saveUserReactionIds(
  playerId: string | undefined,
  kind: UserReactionKind,
  ids: Set<string>,
): void {
  if (!playerId) return
  try {
    localStorage.setItem(storageKey(playerId, kind), JSON.stringify([...ids]))
  } catch {
    // ignore storage errors
  }
}
