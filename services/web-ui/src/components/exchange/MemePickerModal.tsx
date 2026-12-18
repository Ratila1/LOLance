import { useEffect } from 'react'
import { createPortal } from 'react-dom'
import type { MarketInstrument } from '@/store/ExchangeContext'
import { MemePicker } from './MemePicker'
import { CloseIcon } from '@/components/ui/icons'

interface MemePickerModalProps {
  open: boolean
  onClose: () => void
  onSelect: (instrument: MarketInstrument) => void
}

export function MemePickerModal({ open, onClose, onSelect }: MemePickerModalProps) {
  useEffect(() => {
    if (!open) return
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose()
    }
    const previousOverflow = document.body.style.overflow
    document.addEventListener('keydown', onKey)
    document.body.style.overflow = 'hidden'
    return () => {
      document.removeEventListener('keydown', onKey)
      document.body.style.overflow = previousOverflow
    }
  }, [open, onClose])

  if (!open) return null

  return createPortal(
    <div
      className="modal-backdrop"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) onClose()
      }}
    >
      <div className="modal" role="dialog" aria-modal="true" aria-labelledby="meme-picker-title">
        <div className="modal__head">
          <h2 id="meme-picker-title">Карточка мема</h2>
          <button type="button" className="modal__close" onClick={onClose} aria-label="Закрыть выбор мема">
            <CloseIcon width={16} height={16} />
          </button>
        </div>
        <p className="modal__lead">Выберите мем, чтобы открыть его карточку.</p>
        <MemePicker onSelect={onSelect} autoFocus />
      </div>
    </div>,
    document.body,
  )
}
