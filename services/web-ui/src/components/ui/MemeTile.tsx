import { useEffect, useState } from 'react'
import { BoltIcon, CapyIcon, CatIcon, WaitIcon } from './icons'
import { normalizeImageUrl } from '@/utils/images'

const MAP: Record<string, { Icon: typeof CapyIcon; bg: string; fg: string }> = {
  capy: { Icon: CapyIcon, bg: 'var(--tile-capy-bg)', fg: 'var(--tile-capy-fg)' },
  cat: { Icon: CatIcon, bg: 'var(--tile-cat-bg)', fg: 'var(--tile-cat-fg)' },
  wait: { Icon: WaitIcon, bg: 'var(--tile-wait-bg)', fg: 'var(--tile-wait-fg)' },
  fsc: { Icon: BoltIcon, bg: 'var(--tile-fsc-bg)', fg: 'var(--tile-fsc-fg)' },
}

export function MemeTile({ id, imageUrl }: { id: string; imageUrl?: string }) {
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    setFailed(false)
  }, [imageUrl])

  const src = normalizeImageUrl(imageUrl)
  if (src && !failed) {
    return (
      <span className="meme-tile" aria-hidden="true" style={{ overflow: 'hidden' }}>
        <img
          src={src}
          alt=""
          loading="lazy"
          decoding="async"
          style={{ width: '100%', height: '100%', objectFit: 'cover' }}
          onError={() => setFailed(true)}
        />
      </span>
    )
  }
  const entry = MAP[id.toLowerCase()] ?? MAP.fsc
  const { Icon, bg, fg } = entry
  return (
    <span className="meme-tile" style={{ background: bg, color: fg }} aria-hidden="true">
      <Icon />
    </span>
  )
}
