import { useState } from 'react'
import { TickerSubscribeModal } from '@/components/notifications/TickerSubscribeModal'
import { BellIcon } from '@/components/ui/icons'
import { useNotifications } from '@/store/NotificationsContext'

interface TickerAlertButtonProps {
  ticker: string
  compact?: boolean
}

export function TickerAlertButton({ ticker, compact = false }: TickerAlertButtonProps) {
  const [open, setOpen] = useState(false)
  const { activeCountForTicker } = useNotifications()
  const count = activeCountForTicker(ticker)

  return (
    <>
      <button
        type="button"
        className={compact ? 'btn btn--sm bell-btn' : 'btn bell-btn'}
        aria-label={`Уведомления для ${ticker}`}
        title={`Настроить уведомления по ${ticker}`}
        onClick={() => setOpen(true)}
      >
        <BellIcon className="btn__icon" />
        {!compact && <span>Уведомления</span>}
        {count > 0 && <span className="bell-btn__badge">{count}</span>}
      </button>
      {open && <TickerSubscribeModal ticker={ticker} onClose={() => setOpen(false)} />}
    </>
  )
}
