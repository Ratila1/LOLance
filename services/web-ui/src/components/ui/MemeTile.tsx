import type { MemeId } from '@/data/memes'
import { BoltIcon, CapyIcon, CatIcon, WaitIcon } from './icons'

const MAP = {
  capy: { Icon: CapyIcon, bg: 'var(--tile-capy-bg)', fg: 'var(--tile-capy-fg)' },
  cat: { Icon: CatIcon, bg: 'var(--tile-cat-bg)', fg: 'var(--tile-cat-fg)' },
  wait: { Icon: WaitIcon, bg: 'var(--tile-wait-bg)', fg: 'var(--tile-wait-fg)' },
  fsc: { Icon: BoltIcon, bg: 'var(--tile-fsc-bg)', fg: 'var(--tile-fsc-fg)' },
} as const

export function MemeTile({ id }: { id: MemeId }) {
  const { Icon, bg, fg } = MAP[id]
  return (
    <span className="meme-tile" style={{ background: bg, color: fg }} aria-hidden="true">
      <Icon />
    </span>
  )
}
