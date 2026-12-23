import { useEffect, useRef, type ReactNode } from 'react'
import { createPortal } from 'react-dom'

interface DialogProps {
  onClose: () => void
  labelledBy?: string
  className?: string
  children: ReactNode
  closeOnBackdrop?: boolean
  closeOnEscape?: boolean
  /** На узких экранах превращать окно в нижнюю шторку со свайпом вниз. */
  sheet?: boolean
}

/**
 * Модальное окно на нативном <dialog>: showModal() даёт top-layer,
 * inert-фон, focus trap и возврат фокуса без ручного кода.
 * Рендерим в body порталом, чтобы окно не зависело от overflow/transform родителей.
 */
export function Dialog({
  onClose,
  labelledBy,
  className = '',
  children,
  closeOnBackdrop = true,
  closeOnEscape = true,
  sheet = false,
}: DialogProps) {
  const ref = useRef<HTMLDialogElement>(null)
  const onCloseRef = useRef(onClose)
  onCloseRef.current = onClose
  const dragRef = useRef<{ startY: number } | null>(null)

  const beginSheetDrag = (event: React.PointerEvent<HTMLDivElement>) => {
    if (!sheet) return
    if (ref.current) ref.current.style.animation = 'none'
    dragRef.current = { startY: event.clientY }
    event.currentTarget.setPointerCapture?.(event.pointerId)
  }
  const moveSheetDrag = (event: React.PointerEvent<HTMLDivElement>) => {
    const dialog = ref.current
    if (!dialog || !dragRef.current) return
    const dy = Math.max(0, event.clientY - dragRef.current.startY)
    dialog.style.transition = 'none'
    dialog.style.transform = `translateY(${dy}px)`
  }
  const endSheetDrag = (event: React.PointerEvent<HTMLDivElement>) => {
    const dialog = ref.current
    const start = dragRef.current
    dragRef.current = null
    if (!dialog || !start) return
    const dy = Math.max(0, event.clientY - start.startY)
    dialog.style.transition = 'transform 0.2s ease'
    dialog.style.transform = ''
    if (dy > 90) onCloseRef.current()
  }

  useEffect(() => {
    const dialog = ref.current
    if (!dialog) return
    if (!dialog.open) {
      if (typeof dialog.showModal === 'function') {
        try {
          dialog.showModal()
        } catch {
          dialog.setAttribute('open', '')
        }
      } else {
        dialog.setAttribute('open', '')
      }
    }
    return () => {
      if (dialog.open && typeof dialog.close === 'function') {
        try {
          dialog.close()
        } catch {
          // jsdom и старые движки могут не реализовывать close()
        }
      }
    }
  }, [])

  if (typeof document === 'undefined') return null

  return createPortal(
    <dialog
      ref={ref}
      className={`app-dialog${sheet ? ' app-dialog--sheet' : ''} ${className}`.trim()}
      aria-labelledby={labelledBy}
      aria-modal="true"
      onCancel={(event) => {
        event.preventDefault()
        if (closeOnEscape) onCloseRef.current()
      }}
      onClick={(event) => {
        if (closeOnBackdrop && event.target === event.currentTarget) onCloseRef.current()
      }}
    >
      {sheet && (
        <div
          className="sheet-handle"
          aria-hidden="true"
          onPointerDown={beginSheetDrag}
          onPointerMove={moveSheetDrag}
          onPointerUp={endSheetDrag}
          onPointerCancel={endSheetDrag}
        />
      )}
      {children}
    </dialog>,
    document.body,
  )
}
