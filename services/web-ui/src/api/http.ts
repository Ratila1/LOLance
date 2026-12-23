export class TimeoutError extends Error {
  constructor() {
    super('Сервер слишком долго не отвечает')
    this.name = 'TimeoutError'
  }
}

/**
 * fetch с жёстким таймаутом и поддержкой внешнего AbortSignal.
 * Бросает TimeoutError, если сервер не ответил за timeoutMs.
 */
export async function fetchWithTimeout(
  input: string,
  init: RequestInit = {},
  timeoutMs = 15_000,
): Promise<Response> {
  const controller = new AbortController()
  const external = init.signal ?? null
  let timedOut = false

  const onExternalAbort = () => controller.abort(external?.reason)
  if (external) {
    if (external.aborted) controller.abort(external.reason)
    else external.addEventListener('abort', onExternalAbort, { once: true })
  }

  const timer = setTimeout(() => {
    timedOut = true
    controller.abort()
  }, timeoutMs)

  try {
    return await fetch(input, { ...init, signal: controller.signal })
  } catch (error) {
    if (timedOut) throw new TimeoutError()
    throw error
  } finally {
    clearTimeout(timer)
    external?.removeEventListener('abort', onExternalAbort)
  }
}
