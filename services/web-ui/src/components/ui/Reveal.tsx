import { useEffect, useRef, useState, type ReactNode } from 'react'

interface Props { children: ReactNode; delay?: number; className?: string }

/**
 * Плавное появление блока при попадании в экран.
 * Без IntersectionObserver или при prefers-reduced-motion показывает сразу.
 */
export function Reveal({ children, delay = 0, className = '' }: Props) {
  const ref = useRef<HTMLDivElement>(null)
  const supported = typeof IntersectionObserver !== 'undefined'
  const reducedMotion = typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia('(prefers-reduced-motion: reduce)').matches
  const [visible, setVisible] = useState(!supported || reducedMotion)

  useEffect(() => {
    if (!supported || reducedMotion) return
    const el = ref.current
    if (!el) return
    // threshold 0: высокие блоки (таблицы на 300+ строк) тоже считаются пересекающимися,
    // поэтому принудительный таймаут-фолбэк не нужен.
    const io = new IntersectionObserver(
      ([e]) => {
        if (e.isIntersecting) {
          setVisible(true)
          io.disconnect()
        }
      },
      { threshold: 0 },
    )
    io.observe(el)
    return () => io.disconnect()
  }, [supported, reducedMotion])

  return (
    <div ref={ref} className={`reveal${visible ? ' is-visible' : ''} ${className}`.trim()} style={{ ['--d' as string]: `${delay}ms` }}>
      {children}
    </div>
  )
}
