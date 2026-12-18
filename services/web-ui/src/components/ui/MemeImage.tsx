import { useEffect, useState, type ReactNode } from 'react'
import { Diamond } from './icons'
import { normalizeImageUrl } from '@/utils/images'

interface MemeImageProps {
  src?: string | null
  alt: string
  className?: string
  imgClassName?: string
  fallback?: ReactNode
  loading?: 'lazy' | 'eager'
}

/** Изображение мема с корректным относительным URL и аккуратной заглушкой вместо битого <img>. */
export function MemeImage({ src, alt, className = '', imgClassName = '', fallback, loading = 'lazy' }: MemeImageProps) {
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    setFailed(false)
  }, [src])

  const normalized = normalizeImageUrl(src)

  if (!normalized || failed) {
    return (
      <span className={`meme-image-fallback ${className}`.trim()} role="img" aria-label={alt}>
        {fallback ?? <Diamond width={20} height={20} />}
      </span>
    )
  }

  return (
    <img
      src={normalized}
      alt={alt}
      className={`meme-image ${imgClassName}`.trim()}
      loading={loading}
      decoding="async"
      onError={() => setFailed(true)}
    />
  )
}
