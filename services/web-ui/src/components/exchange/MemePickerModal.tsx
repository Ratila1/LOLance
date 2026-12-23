import type { MarketInstrument } from '@/store/ExchangeContext'
import { Dialog } from '@/components/ui/Dialog'
import { MemePicker } from './MemePicker'
import { CloseIcon } from '@/components/ui/icons'

interface MemePickerModalProps {
  open: boolean
  onClose: () => void
  onSelect: (instrument: MarketInstrument) => void
}

export function MemePickerModal({ open, onClose, onSelect }: MemePickerModalProps) {
  if (!open) return null

  return (
    <Dialog className="modal" labelledBy="meme-picker-title" onClose={onClose} sheet>
      <div className="modal__head">
        <h2 id="meme-picker-title">Карточка мема</h2>
        <button type="button" className="modal__close" onClick={onClose} aria-label="Закрыть выбор мема">
          <CloseIcon width={16} height={16} />
        </button>
      </div>
      <p className="modal__lead">Выберите мем, чтобы открыть его карточку.</p>
      <MemePicker onSelect={onSelect} autoFocus />
    </Dialog>
  )
}
