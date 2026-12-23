import { useEffect, useState, type ReactNode } from 'react'
import { normalizeImageUrl } from '@/utils/images'
import { Diamond } from './icons'

interface MemeStageProps {
  src?: string | null
  alt: string
  className?: string
  loading?: 'lazy' | 'eager'
  fallback?: ReactNode
}

/**
 * Сцена для мема: картинка всегда видна целиком (object-fit: contain),
 * а свободное место заполняется размытой копией того же изображения,
 * поэтому кадр любого формата не выглядит обрезанным или с пустыми полями.
 */
export function MemeStage({
  src,
  alt,
  className = '',
  loading = 'lazy',
  fallback,
}: MemeStageProps) {
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    setFailed(false)
  }, [src])

  const normalized = normalizeImageUrl(src)

  if (!normalized || failed) {
    return (
      <span
        className={`meme-stage meme-image-fallback ${className}`.trim()}
        role="img"
        aria-label={alt}
      >
        {fallback ?? <Diamond width={20} height={20} />}
      </span>
    )
  }

  return (
    <span className={`meme-stage ${className}`.trim()}>
      <img
        className="meme-stage__backdrop"
        src={normalized}
        alt=""
        aria-hidden="true"
        loading={loading}
        decoding="async"
      />
      <img
        className="meme-stage__image"
        src={normalized}
        alt={alt}
        loading={loading}
        decoding="async"
        onError={() => setFailed(true)}
      />
    </span>
  )
}
