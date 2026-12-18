import { useEffect, useRef, useState, type ReactNode } from 'react'

interface Props { children: ReactNode; delay?: number; className?: string }

/** Плавное появление блока при попадании в экран. Без IntersectionObserver показывает сразу. */
export function Reveal({ children, delay = 0, className = '' }: Props) {
  const ref = useRef<HTMLDivElement>(null)
  const supported = typeof IntersectionObserver !== 'undefined'
  const [visible, setVisible] = useState(!supported)

  useEffect(() => {
    const el = ref.current
    if (!el || !supported) return
    // Элемент может быть выше экрана (таблица на 300+ строк): порог 0.08
    // для него недостижим, и контент навсегда остаётся прозрачным.
    const io = new IntersectionObserver(
      ([e]) => { if (e.isIntersecting) { setVisible(true); io.disconnect() } },
      { threshold: 0 },
    )
    io.observe(el)
    // Страховка на случай, когда observer не сработал (например, элемент
    // изначально вне вьюпорта и пользователь не скроллил).
    const fallback = setTimeout(() => setVisible(true), 800)
    return () => {
      io.disconnect()
      clearTimeout(fallback)
    }
  }, [supported])

  return (
    <div ref={ref} className={`reveal${visible ? ' is-visible' : ''} ${className}`.trim()} style={{ ['--d' as string]: `${delay}ms` }}>
      {children}
    </div>
  )
}
