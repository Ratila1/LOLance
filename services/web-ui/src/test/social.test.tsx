import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from '@/App'
import { PublishMemeModal } from '@/components/social/PublishMemeModal'

const mockPageResponse = {
  content: [
    {
      id: '11111111-1111-1111-1111-111111111111',
      ticker: 'CAPY',
      title: 'Капибара пережила понедельник',
      description: 'Когда неделя уже началась.',
      imageUrl: '/api/v1/memes/11111111-1111-1111-1111-111111111111/image',
      contentType: 'image/webp',
      fileSizeBytes: 12345,
      source: 'STARTER',
      sourceChannel: 'капибара_на_чилле',
      viralityScore: 95.5,
      trendPhase: 'PEAK',
      status: 'ACTIVE',
      tags: ['капибара'],
      createdAt: '2026-12-14T09:00:00Z',
      updatedAt: '2026-12-14T09:00:00Z',
    },
    {
      id: '22222222-2222-2222-2222-222222222222',
      ticker: 'CAT',
      title: 'Кот в шоке узнал цену',
      description: 'Проверил курс один раз.',
      imageUrl: '/api/v1/memes/22222222-2222-2222-2222-222222222222/image',
      contentType: 'image/webp',
      fileSizeBytes: 12345,
      source: 'STARTER',
      sourceChannel: 'кот_в_шоке',
      viralityScore: 80.2,
      trendPhase: 'RISING',
      status: 'ACTIVE',
      tags: ['кот'],
      createdAt: '2026-12-14T08:00:00Z',
      updatedAt: '2026-12-14T08:00:00Z',
    },
  ],
  totalElements: 2,
  totalPages: 1,
  number: 0,
  size: 9,
}

function gqlResponse(data: unknown) {
  return new Response(JSON.stringify({ data }), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  })
}

afterEach(() => {
  localStorage.clear()
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe('SocialPage', () => {
  it('loads memes from BFF, renders Statistics and Share buttons', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      if (q.includes('GetMemes')) {
        return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
      }
      return Promise.reject(new Error('unmocked query'))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent('Лента мемов')
    expect(await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Кот в шоке узнал цену' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'В тренде' })).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: /Поделиться/ }).length).toBeGreaterThan(0)
    expect(screen.queryByRole('button', { name: /Обсудить|К обсуждению/ })).not.toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: /Статистика/ }).length).toBeGreaterThan(0)
    expect(screen.getAllByRole('main')).toHaveLength(1)
    expect(fetchMock).toHaveBeenCalledWith(
      '/graphql',
      expect.objectContaining({ method: 'POST' }),
    )
  })

  it('filters memes by search query and opens statistics modal via BFF', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      if (q.includes('GetOrders')) {
        return Promise.resolve(gqlResponse({ orders: [] }))
      }
      if (q.includes('GetPortfolio')) {
        return Promise.resolve(gqlResponse({ portfolio: { cashBalance: 1000, positions: [] } }))
      }
      if (q.includes('GetNotifications') || q.includes('Subscriptions')) {
        return Promise.resolve(gqlResponse({ notifications: { content: [] }, subscriptions: [] }))
      }
      if (q.includes('GetMemeDetail')) {
        return Promise.resolve(
          gqlResponse({
            memeDetail: {
              meme: mockPageResponse.content[0],
              history: [
                {
                  id: 1,
                  viralityScore: 95.5,
                  velocity: 4.2,
                  syntheticViews: 1500,
                  syntheticReactions: 248,
                  phase: 'PEAK',
                  recordedAt: '2026-12-14T09:00:00Z',
                },
              ],
            },
          }),
        )
      }
      if (q.includes('GetMemes')) {
        return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
      }
      return Promise.reject(new Error('unmocked query'))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })

    const search = screen.getByPlaceholderText('Поиск по мемам')
    await userEvent.type(search, 'Кот')
    expect(screen.queryByRole('heading', { name: 'Капибара пережила понедельник' })).not.toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Кот в шоке узнал цену' })).toBeInTheDocument()

    await userEvent.clear(search)
    const statsButtons = screen.getAllByRole('button', { name: /Статистика/ })
    await userEvent.click(statsButtons[0])

    await waitFor(() => {
      expect(screen.getByRole('dialog')).toBeInTheDocument()
    })
    expect(fetchMock).toHaveBeenCalledWith(
      '/graphql',
      expect.objectContaining({
        body: expect.stringContaining('GetMemeDetail'),
      }),
    )
  })

  it('prompts unauthenticated user to login when trying to like or comment', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      if (q.includes('GetMemes')) {
        return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
      }
      return Promise.reject(new Error('unmocked query'))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })

    const likeButtons = screen.getAllByTitle('Поставить лайк')
    await userEvent.click(likeButtons[0])

    const statusBanner = screen.getByRole('status')
    expect(statusBanner).toHaveTextContent('Чтобы ставить лайки и оставлять комментарии, войдите в аккаунт.')
    expect(within(statusBanner).getByRole('link', { name: 'Войти' })).toHaveAttribute('href', '/login')
  })

  it('automatically loads next batch when scrolling to bottom sentinel', async () => {
    const observerCallback: { current?: IntersectionObserverCallback } = {}
    class MockIntersectionObserver implements IntersectionObserver {
      readonly root = null
      readonly rootMargin = '0px'
      readonly thresholds = [0]
      constructor(cb: IntersectionObserverCallback) {
        observerCallback.current = cb
      }
      observe() {}
      unobserve() {}
      disconnect() {}
      takeRecords(): IntersectionObserverEntry[] {
        return []
      }
    }
    vi.stubGlobal('IntersectionObserver', MockIntersectionObserver)

    const page0 = { ...mockPageResponse, totalPages: 2, totalElements: 3 }
    const page1 = {
      ...mockPageResponse,
      number: 1,
      totalPages: 2,
      totalElements: 3,
      content: [
        {
          ...mockPageResponse.content[0],
          id: '33333333-3333-3333-3333-333333333333',
          ticker: 'DOGE',
          title: 'Собака на луне',
        },
      ],
    }

    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      if (body.variables?.page === 1) {
        return Promise.resolve(gqlResponse({ memes: page1 }))
      }
      return Promise.resolve(gqlResponse({ memes: page0 }))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })
    expect(screen.queryByRole('button', { name: /Загрузить ещё/ })).not.toBeInTheDocument()
    const sentinel = await screen.findByTestId('social-load-more-sentinel')

    observerCallback.current?.(
      [{
        boundingClientRect: sentinel.getBoundingClientRect(),
        intersectionRatio: 1,
        intersectionRect: sentinel.getBoundingClientRect(),
        isIntersecting: true,
        rootBounds: null,
        target: sentinel,
        time: performance.now(),
      }],
      {} as IntersectionObserver,
    )

    expect(await screen.findByRole('heading', { name: 'Собака на луне' })).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledWith(
      '/graphql',
      expect.objectContaining({
        body: expect.stringContaining('"page":1'),
      }),
    )

    vi.unstubAllGlobals()
  })

  it('uploads an image file via PublishMemeModal and sends imageBase64', async () => {
    const onCreated = vi.fn()
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      gqlResponse({
        createMeme: mockPageResponse.content[0],
      }),
    )

    render(<PublishMemeModal onClose={vi.fn()} onCreated={onCreated} />)

    await userEvent.type(screen.getByPlaceholderText('CAPY'), 'capy')
    await userEvent.type(screen.getByPlaceholderText('Капибара пережила понедельник'), 'Тестовый мем')

    const file = new File(['hello-webp'], 'capy.webp', { type: 'image/webp' })
    const fileInput = screen.getByTestId('meme-file-input') as HTMLInputElement
    await userEvent.upload(fileInput, file)

    expect(await screen.findByAltText('Предпросмотр мема')).toBeInTheDocument()
    expect(screen.getByText('capy.webp')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Опубликовать' }))

    await waitFor(() => {
      expect(onCreated).toHaveBeenCalledTimes(1)
    })
    const [, init] = fetchMock.mock.calls[0]
    const body = JSON.parse(String(init?.body))
    expect(body.variables.input.imagePath).toBe('capy.webp')
    expect(body.variables.input.contentType).toBe('image/webp')
    expect(body.variables.input.imageBase64).toBeTruthy()
  })

  it('keeps the highest virality meme as featured even when fresh memes are listed first', async () => {
    const freshFirstPage = {
      ...mockPageResponse,
      content: [
        {
          ...mockPageResponse.content[1],
          viralityScore: 10.0,
        },
        mockPageResponse.content[0],
      ],
    }

    vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      return Promise.resolve(gqlResponse({ memes: freshFirstPage }))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    const featuredHeading = await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })
    expect(featuredHeading.closest('.featured-meme')).not.toBeNull()
  })

  it('allows only one like and one repost per authenticated user and syncs with detail modal', async () => {
    localStorage.setItem('lolance_auth_token', 'test-token')
    localStorage.setItem(
      'lolance_auth_user',
      JSON.stringify({ playerId: 'player-1', email: 'u@example.com', displayName: 'User' }),
    )

    let reactionCalls = 0
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      if (String(input).includes('/api/auth/me')) {
        return Promise.resolve(
          new Response(JSON.stringify({ playerId: 'player-1', email: 'u@example.com', displayName: 'User' }), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          }),
        )
      }
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      if (q.includes('GetOrders')) {
        return Promise.resolve(gqlResponse({ orders: [] }))
      }
      if (q.includes('GetPortfolio')) {
        return Promise.resolve(gqlResponse({ portfolio: { cashBalance: 1000, positions: [] } }))
      }
      if (q.includes('GetNotifications') || q.includes('Subscriptions')) {
        return Promise.resolve(gqlResponse({ notifications: { content: [] }, subscriptions: [] }))
      }
      if (q.includes('RecordMemeReactions')) {
        reactionCalls += 1
        const isLike = body.variables?.input?.likes > 0
        return Promise.resolve(
          gqlResponse({
            recordMemeReactions: {
              memeId: mockPageResponse.content[0].id,
              ticker: 'CAPY',
              viewsCount: 1500,
              likesCount: isLike ? 249 : 249,
              repostsCount: isLike ? 55 : 56,
              commentsCount: 19,
              viralityScore: 95.6,
              trendPhase: 'PEAK',
              forecastScore: 96.0,
              forecastDirection: 'UP',
              history: [],
            },
          }),
        )
      }
      if (q.includes('GetMemeDetail')) {
        return Promise.resolve(
          gqlResponse({
            memeDetail: {
              meme: {
                ...mockPageResponse.content[0],
                likesCount: 249,
                repostsCount: 56,
              },
              history: [],
            },
          }),
        )
      }
      if (q.includes('GetMemes')) {
        return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
      }
      return Promise.reject(new Error('unmocked query'))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })

    const likeBtn = screen.getAllByTitle('Поставить лайк')[0]
    await userEvent.click(likeBtn)

    await waitFor(() => {
      expect(screen.getAllByTitle('Вы уже поставили лайк')[0]).toBeDisabled()
    })
    expect(reactionCalls).toBe(1)

    // Clicking again does nothing
    await userEvent.click(screen.getAllByTitle('Вы уже поставили лайк')[0])
    expect(reactionCalls).toBe(1)

    // Share / repost button works once
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
    const shareBtn = screen.getAllByRole('button', { name: /Поделиться/ })[0]
    await userEvent.click(shareBtn)

    await waitFor(() => {
      expect(screen.getAllByTitle('Вы уже поделились этим мемом')[0]).toBeDisabled()
    })
    expect(writeText).toHaveBeenCalledWith(
      expect.stringMatching(/\/exchange\/meme\/11111111-1111-1111-1111-111111111111$/),
    )
    expect(reactionCalls).toBe(2)

    // Open detail modal and verify both buttons are already marked & disabled
    await userEvent.click(screen.getAllByRole('button', { name: /Статистика/ })[0])
    const dialog = await screen.findByRole('dialog')
    expect(dialog.tagName).toBe('DIALOG')
    expect(within(dialog).getByRole('button', { name: /Лайк поставлен/ })).toBeDisabled()
    expect(within(dialog).getByRole('button', { name: /Репост сделан/ })).toBeDisabled()
    expect(fetchMock).toHaveBeenCalled()
  })

  it('prompts unauthenticated user to login when trying to share', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      if (q.includes('GetMemes')) {
        return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
      }
      return Promise.reject(new Error('unmocked query'))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })

    const shareButtons = screen.getAllByRole('button', { name: /Поделиться/ })
    await userEvent.click(shareButtons[0])

    const statusBanner = screen.getByRole('status')
    expect(statusBanner).toHaveTextContent('Чтобы делать репосты, войдите в аккаунт.')
    expect(within(statusBanner).getByRole('link', { name: 'Войти' })).toHaveAttribute('href', '/login')
  })

  it('shows virality and forecast only when history has a time interval between start and end', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      if (q.includes('GetMemeDetail')) {
        return Promise.resolve(
          gqlResponse({
            memeDetail: {
              meme: mockPageResponse.content[0],
              history: [
                {
                  id: 1,
                  viralityScore: 95.5,
                  velocity: 4.2,
                  syntheticViews: 1500,
                  syntheticReactions: 248,
                  phase: 'PEAK',
                  recordedAt: '2026-12-14T09:00:00Z',
                },
              ],
            },
          }),
        )
      }
      if (q.includes('GetMemes')) {
        return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
      }
      return Promise.reject(new Error('unmocked query'))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })
    await userEvent.click(screen.getAllByRole('button', { name: /Статистика/ })[0])

    const dialog = await screen.findByRole('dialog')
    expect(
      await within(dialog).findByText(/Прогноз и динамика вирусности появляются при наличии временного интервала/),
    ).toBeInTheDocument()
    expect(within(dialog).getByText('Прогноз: недостаточно данных')).toBeInTheDocument()
    expect(within(dialog).queryByText('История виральности')).not.toBeInTheDocument()

    // Now simulate a valid >= 1 min span between start and end snapshots
    fetchMock.mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetMemeDetail')) {
        return Promise.resolve(
          gqlResponse({
            memeDetail: {
              meme: mockPageResponse.content[0],
              history: [
                {
                  id: 2,
                  viralityScore: 95.5,
                  velocity: 4.2,
                  syntheticViews: 1500,
                  syntheticReactions: 248,
                  phase: 'PEAK',
                  recordedAt: '2026-12-14T09:05:00Z',
                },
                {
                  id: 1,
                  viralityScore: 91.3,
                  velocity: 1.1,
                  syntheticViews: 1200,
                  syntheticReactions: 200,
                  phase: 'RISING',
                  recordedAt: '2026-12-14T09:00:00Z',
                },
              ],
            },
          }),
        )
      }
      return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
    })

    await userEvent.click(within(dialog).getByRole('button', { name: 'Закрыть окно' }))
    await userEvent.click(screen.getAllByRole('button', { name: /Статистика/ })[0])

    const reopened = await screen.findByRole('dialog')
    expect(await within(reopened).findByText('История виральности')).toBeInTheDocument()
    expect(within(reopened).getAllByText('95.5').length).toBeGreaterThanOrEqual(2)
  })

  it('polls memes every 10 seconds and updates likes without page reload', async () => {
    await import('@/pages/SocialPage')
    vi.useFakeTimers()

    let pollCount = 0
    vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      const q = String(body.query ?? '')
      if (q.includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      if (q.includes('GetMemes')) {
        pollCount += 1
        const likes = pollCount === 1 ? 123 : 456
        return Promise.resolve(
          gqlResponse({
            memes: {
              ...mockPageResponse,
              content: [
                { ...mockPageResponse.content[0], likesCount: likes },
                { ...mockPageResponse.content[1], likesCount: 10 },
              ],
            },
          }),
        )
      }
      return Promise.reject(new Error('unmocked query'))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    await act(async () => {
      await vi.advanceTimersByTimeAsync(0)
    })
    for (let i = 0; i < 10 && pollCount === 0; i += 1) {
      await act(async () => {
        await Promise.resolve()
      })
    }
    await act(async () => {
      await Promise.resolve()
    })
    expect(screen.getByRole('heading', { name: 'Капибара пережила понедельник' })).toBeInTheDocument()
    expect(screen.getAllByText(/123/).length).toBeGreaterThan(0)

    await act(async () => {
      await vi.advanceTimersByTimeAsync(10_000)
    })
    for (let i = 0; i < 10 && pollCount < 2; i += 1) {
      await act(async () => {
        await Promise.resolve()
      })
    }
    await act(async () => {
      await Promise.resolve()
    })

    expect(pollCount).toBeGreaterThanOrEqual(2)
    expect(screen.getAllByText(/456/).length).toBeGreaterThan(0)
  })
})
