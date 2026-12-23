import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { AppErrorBoundary } from '@/components/ui/ErrorBoundary'

function Boom(): never {
  throw new Error('boom')
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('AppErrorBoundary', () => {
  it('показывает запасной экран, когда дочерний компонент падает при рендере', () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    render(
      <AppErrorBoundary>
        <Boom />
      </AppErrorBoundary>,
    )

    expect(screen.getByRole('alert')).toHaveTextContent(/Что-то пошло не так/)
    expect(screen.getByRole('button', { name: /Перезагрузить/ })).toBeInTheDocument()
  })

  it('рендерит детей без изменений, пока ошибки нет', () => {
    render(
      <AppErrorBoundary>
        <p>Контент</p>
      </AppErrorBoundary>,
    )
    expect(screen.getByText('Контент')).toBeInTheDocument()
  })
})
