import { afterEach, describe, expect, it, vi } from 'vitest'
import { login, resendVerification } from '@/api/auth'

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

function jsonResponse(body: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => (typeof body === 'string' ? body : JSON.stringify(body)),
    json: async () => body,
  } as unknown as Response
}

describe('api/auth сетевые границы', () => {
  it('превращает некорректный JSON в 200-ответе в понятную ошибку, а не в SyntaxError', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse('<html>not json</html>', 200)))
    await expect(login({ email: 'a@b.c', password: 'secret' })).rejects.toThrow(/Некорректный ответ сервера/)
  })

  it('прерывает зависший запрос по таймауту', async () => {
    vi.useFakeTimers()
    vi.stubGlobal(
      'fetch',
      vi.fn((_url: string, init?: RequestInit) =>
        new Promise<Response>((_resolve, reject) => {
          init?.signal?.addEventListener('abort', () => {
            reject(new DOMException('Aborted', 'AbortError'))
          })
        }),
      ),
    )

    const pending = login({ email: 'a@b.c', password: 'secret' })
    const assertion = expect(pending).rejects.toThrow(/долго|не ответил/i)
    await vi.advanceTimersByTimeAsync(16_000)
    await assertion
  })

  it('resendVerification тоже проходит через таймаут и проверку ответа', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse({ detail: 'Нет такого email' }, 404)))
    await expect(resendVerification('a@b.c')).rejects.toThrow('Нет такого email')
  })
})
