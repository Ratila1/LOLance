import { useCallback, useEffect, useRef } from 'react'

/**
 * Двигает декоративный «бегунок» под активную кнопку в группе
 * ([aria-pressed="true"] / [aria-current="page"] / [aria-selected="true"]).
 * Контейнеру нужен класс .has-indicator и position: relative (задаётся в CSS).
 */
export function useSlidingIndicator<T extends HTMLElement = HTMLDivElement>(deps: unknown[] = []) {
  const ref = useRef<T>(null)

  const update = useCallback(() => {
    const el = ref.current
    if (!el) return
    const active = el.querySelector<HTMLElement>(
      '[aria-pressed="true"], [aria-current="page"], [aria-selected="true"]',
    )
    if (!active) return
    const rect = el.getBoundingClientRect()
    const activeRect = active.getBoundingClientRect()
    const styles = getComputedStyle(active)
    const indicatorBg = styles.getPropertyValue('--indicator-bg').trim()
    el.classList.add('has-indicator')
    el.style.setProperty('--indicator-x', `${activeRect.left - rect.left - el.clientLeft}px`)
    el.style.setProperty('--indicator-y', `${activeRect.top - rect.top - el.clientTop}px`)
    el.style.setProperty('--indicator-w', `${activeRect.width}px`)
    el.style.setProperty('--indicator-h', `${activeRect.height}px`)
    if (indicatorBg) el.style.setProperty('--indicator-bg', indicatorBg)
  }, [])

  useEffect(() => {
    update()
    const el = ref.current
    if (!el) return
    const observer = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(update) : null
    observer?.observe(el)
    window.addEventListener('resize', update)
    const timer = window.setTimeout(update, 0)
    return () => {
      observer?.disconnect()
      window.removeEventListener('resize', update)
      window.clearTimeout(timer)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [update, ...deps])

  return { ref, update }
}
