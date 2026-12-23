import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, render } from '@testing-library/react'
import { Reveal } from '@/components/ui/Reveal'

type ObserverCallback = (entries: Array<{ isIntersecting: boolean }>) => void

let observerCallbacks: ObserverCallback[] = []

class CapturingObserver {
  private callback: ObserverCallback
  constructor(callback: ObserverCallback) {
    this.callback = callback
    observerCallbacks.push(callback)
  }
  observe() {}
  unobserve() {}
  disconnect() {}
  takeRecords() {
    return []
  }
}

class NeverIntersectingObserver {
  observe() {}
  unobserve() {}
  disconnect() {}
  takeRecords() {
    return []
  }
}

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  observerCallbacks = []
})

describe('Reveal', () => {
  it('не показывает контент, пока IntersectionObserver не сообщил о пересечении (без принудительного таймаута)', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('IntersectionObserver', NeverIntersectingObserver)

    const { container } = render(<Reveal>Котировки</Reveal>)
    const wrapper = container.querySelector('.reveal')
    expect(wrapper).not.toBeNull()
    expect(wrapper).not.toHaveClass('is-visible')

    await act(async () => {
      await vi.advanceTimersByTimeAsync(5_000)
    })

    expect(wrapper).not.toHaveClass('is-visible')
  })

  it('показывает контент, когда элемент попадает во вьюпорт', () => {
    vi.stubGlobal('IntersectionObserver', CapturingObserver)

    const { container } = render(<Reveal>Лента</Reveal>)
    const wrapper = container.querySelector('.reveal')
    expect(wrapper).not.toHaveClass('is-visible')

    act(() => {
      observerCallbacks.forEach((cb) => cb([{ isIntersecting: true }]))
    })

    expect(wrapper).toHaveClass('is-visible')
  })

  it('показывает контент сразу при prefers-reduced-motion: reduce', () => {
    vi.stubGlobal('IntersectionObserver', NeverIntersectingObserver)
    vi.spyOn(window, 'matchMedia').mockImplementation((query: string) => ({
      matches: query.includes('prefers-reduced-motion'),
      media: query,
      onchange: null,
      addListener: () => {},
      removeListener: () => {},
      addEventListener: () => {},
      removeEventListener: () => {},
      dispatchEvent: () => false,
    }))

    const { container } = render(<Reveal>Без анимации</Reveal>)
    expect(container.querySelector('.reveal')).toHaveClass('is-visible')
  })
})
