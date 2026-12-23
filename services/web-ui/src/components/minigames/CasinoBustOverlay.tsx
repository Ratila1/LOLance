import { useEffect } from 'react'
import { CloseIcon } from '@/components/ui/icons'

const BUST_GIF_URL = encodeURI('/казино-рот.gif')

interface CasinoBustOverlayProps {
  onClose: () => void
}

/** Оверлей при полном сливе баланса в мини-играх (0.00 HYP). */
export function CasinoBustOverlay({ onClose }: CasinoBustOverlayProps) {
  useEffect(() => {
    const prevOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'

    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => {
      document.body.style.overflow = prevOverflow
      window.removeEventListener('keydown', onKeyDown)
    }
  }, [onClose])

  return (
    <div
      className="mg-bust"
      role="dialog"
      aria-modal="true"
      aria-labelledby="mg-bust-title"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose()
      }}
    >
      <div className="mg-bust__card">
        <button
          type="button"
          className="btn btn--sm mg-bust__close"
          aria-label="Закрыть"
          onClick={onClose}
        >
          <CloseIcon width={16} height={16} />
        </button>

        <span className="mg-bust__tag">БАЛАНС: 0,00 HYP</span>
        <h2 id="mg-bust-title" className="mg-bust__title">
          Епаный рот этого казино...
        </h2>

        <div className="mg-bust__media">
          <img
            src={BUST_GIF_URL}
            alt="Епаный рот этого казино..."
            className="mg-bust__gif"
          />
        </div>

        <button type="button" className="btn btn--primary mg-bust__btn" onClick={onClose}>
          Ладно, пойду отыгрываться…
        </button>
      </div>
    </div>
  )
}
