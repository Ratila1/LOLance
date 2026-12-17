import { render, screen, waitFor, within } from '@testing-library/react'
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
  vi.restoreAllMocks()
})

describe('SocialPage', () => {
  it('loads memes from BFF, renders Statistics button and hides Share button', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((_input, init) => {
      const body = init?.body ? JSON.parse(String(init.body)) : {}
      if (String(body.query).includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
    })

    render(
      <MemoryRouter initialEntries={['/social']}>
        <App />
      </MemoryRouter>,
    )

    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Лента мемов')
    expect(await screen.findByRole('heading', { name: 'Капибара пережила понедельник' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Кот в шоке узнал цену' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'В тренде' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Поделиться/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Обсудить|К обсуждению/ })).not.toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: /Статистика/ }).length).toBeGreaterThan(0)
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
      return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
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
      if (String(body.query).includes('GetInstruments')) {
        return Promise.resolve(gqlResponse({ instruments: [] }))
      }
      return Promise.resolve(gqlResponse({ memes: mockPageResponse }))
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
      if (String(body.query).includes('GetInstruments')) {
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
})
