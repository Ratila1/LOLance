import { useEffect } from 'react'
import { CloseIcon } from './icons'

interface MemeLightboxProps {
  src: string
  alt: string
  onClose: () => void
}

/** Полноэкранный просмотр изображения мема. */
export function MemeLightbox({ src, alt, onClose }: MemeLightboxProps) {
  useEffect(() => {
    const prevOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'

    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation()
        onClose()
      }
    }

    window.addEventListener('keydown', onKeyDown, true)
    return () => {
      document.body.style.overflow = prevOverflow
      window.removeEventListener('keydown', onKeyDown, true)
    }
  }, [onClose])

  return (
    <div
      className="meme-lightbox"
      role="dialog"
      aria-modal="true"
      aria-label={`Просмотр мема: ${alt}`}
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose()
      }}
    >
      <button
        type="button"
        className="btn btn--sm meme-lightbox__close"
        aria-label="Закрыть просмотр"
        onClick={onClose}
      >
        <CloseIcon width={16} height={16} />
      </button>
      <img src={src} alt={alt} className="meme-lightbox__img" />
    </div>
  )
}
