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
    const io = new IntersectionObserver(
      ([e]) => { if (e.isIntersecting) { setVisible(true); io.disconnect() } },
      { threshold: 0.08, rootMargin: '0px 0px -4% 0px' },
    )
    io.observe(el)
    return () => io.disconnect()
  }, [supported])

  return (
    <div ref={ref} className={`reveal${visible ? ' is-visible' : ''} ${className}`.trim()} style={{ ['--d' as string]: `${delay}ms` }}>
      {children}
    </div>
  )
}
