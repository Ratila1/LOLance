import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, render } from '@testing-library/react'
import { Reveal } from '@/components/ui/Reveal'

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
})

describe('Reveal', () => {
  it('показывает высокий контент, даже если IntersectionObserver не сообщил о пересечении', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('IntersectionObserver', NeverIntersectingObserver)

    const { container } = render(<Reveal>Котировки</Reveal>)
    const wrapper = container.querySelector('.reveal')
    expect(wrapper).not.toBeNull()
    expect(wrapper).not.toHaveClass('is-visible')

    await act(async () => {
      await vi.advanceTimersByTimeAsync(800)
    })

    expect(wrapper).toHaveClass('is-visible')
  })
})
