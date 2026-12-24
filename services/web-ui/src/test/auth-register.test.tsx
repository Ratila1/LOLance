import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'

const mocks = vi.hoisted(() => ({
  register: vi.fn(),
  confirmEmail: vi.fn(),
  resendVerification: vi.fn(),
}))

vi.mock('@/store/AuthContext', () => ({
  useAuth: () => mocks,
}))

vi.mock('@/components/layout/Ticker', () => ({
  Ticker: () => null,
}))

import RegisterPage from '@/pages/RegisterPage'
import ConfirmEmailPage from '@/pages/ConfirmEmailPage'
import { ApiError, confirmEmail, resendVerification } from '@/api/auth'

function renderRoutes(initialPath: string) {
  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <Routes>
        <Route path="/register" element={<RegisterPage />} />
        <Route path="/confirm-email" element={<ConfirmEmailPage />} />
        <Route path="/exchange/portfolio" element={<div>Portfolio</div>} />
        <Route path="/login" element={<div>Login</div>} />
      </Routes>
    </MemoryRouter>,
  )
}

async function fillDetails(user: ReturnType<typeof userEvent.setup>) {
  await user.type(screen.getByLabelText(/^Никнейм/), 'trader')
  await user.type(screen.getByLabelText(/^Email/), 'trader@example.com')
  await user.type(screen.getByLabelText(/^Пароль/), 'password123')
  await user.type(screen.getByLabelText(/^Повторить пароль/), 'password123')
}

describe('email code registration flow', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.register.mockResolvedValue('Код подтверждения отправлен на email.')
    mocks.confirmEmail.mockResolvedValue(undefined)
    mocks.resendVerification.mockResolvedValue(undefined)
  })

  afterEach(() => {
    cleanup()
  })

  it('registers, waits for the code, confirms with email+code, and navigates to portfolio', async () => {
    const user = userEvent.setup()
    renderRoutes('/register')

    await fillDetails(user)
    await user.click(screen.getByRole('button', { name: 'Зарегистрироваться' }))

    await waitFor(() =>
      expect(mocks.register).toHaveBeenCalledWith('trader', 'trader@example.com', 'password123'),
    )
    expect(mocks.confirmEmail).not.toHaveBeenCalled()

    const dialog = await screen.findByRole('dialog', { name: /код из письма/i })
    expect(dialog).toBeInTheDocument()
    expect(dialog.tagName).toBe('DIALOG')
    expect(dialog.closest('.auth-card')).toBeNull()
    expect(dialog.parentElement).toBe(document.body)

    await user.type(screen.getByLabelText(/^Код из письма/, { selector: 'input' }), '246810')
    await user.click(screen.getByRole('button', { name: 'Подтвердить email' }))

    await waitFor(() =>
      expect(mocks.confirmEmail).toHaveBeenCalledWith('trader@example.com', '246810'),
    )
    expect(await screen.findByText('Portfolio')).toBeInTheDocument()
  })

  it('accepts a code pasted with spaces and submits digits only', async () => {
    const user = userEvent.setup()
    renderRoutes('/register')

    await fillDetails(user)
    await user.click(screen.getByRole('button', { name: 'Зарегистрироваться' }))
    await screen.findByRole('dialog', { name: /код из письма/i })

    const codeInput = screen.getByLabelText(/^Код из письма/, { selector: 'input' })
    await user.click(codeInput)
    await user.paste('12 34 56')

    expect(codeInput).toHaveValue('123456')
    await user.click(screen.getByRole('button', { name: 'Подтвердить email' }))
    await waitFor(() =>
      expect(mocks.confirmEmail).toHaveBeenCalledWith('trader@example.com', '123456'),
    )
    expect(await screen.findByText('Portfolio')).toBeInTheDocument()
  })

  it('requires matching passwords and toggles password visibility', async () => {
    const user = userEvent.setup()
    renderRoutes('/register')

    await user.type(screen.getByLabelText(/^Никнейм/), 'trader')
    await user.type(screen.getByLabelText(/^Email/), 'trader@example.com')
    await user.type(screen.getByLabelText(/^Пароль/), 'password123')
    await user.type(screen.getByLabelText(/^Повторить пароль/), 'password124')
    await user.click(screen.getByRole('button', { name: 'Зарегистрироваться' }))

    expect(await screen.findByText('Пароли не совпадают.', { selector: '.field__error' })).toBeInTheDocument()
    expect(mocks.register).not.toHaveBeenCalled()

    await user.click(screen.getByRole('checkbox', { name: 'Показать пароль' }))
    expect(screen.getByLabelText(/^Пароль/)).toHaveAttribute('type', 'text')
    expect(screen.getByLabelText(/^Повторить пароль/)).toHaveAttribute('type', 'text')

    await user.clear(screen.getByLabelText(/^Повторить пароль/))
    await user.type(screen.getByLabelText(/^Повторить пароль/), 'password123')
    await user.click(screen.getByRole('button', { name: 'Зарегистрироваться' }))

    await waitFor(() =>
      expect(mocks.register).toHaveBeenCalledWith('trader', 'trader@example.com', 'password123'),
    )
  })

  it('starts the 60s resend cooldown after registration', async () => {
    const user = userEvent.setup()
    renderRoutes('/register')

    await fillDetails(user)
    await user.click(screen.getByRole('button', { name: 'Зарегистрироваться' }))

    await screen.findByRole('dialog', { name: /код из письма/i })
    expect(await screen.findByRole('button', { name: /Отправить ещё раз \(60s\)/ })).toBeDisabled()
  })

  it('keeps the code dialog open and shows the API error for a wrong code', async () => {
    mocks.confirmEmail.mockRejectedValue(
      new ApiError(400, 'Code is invalid or expired', 'INVALID_CODE'),
    )
    const user = userEvent.setup()
    renderRoutes('/register')

    await fillDetails(user)
    await user.click(screen.getByRole('button', { name: 'Зарегистрироваться' }))
    await screen.findByRole('dialog', { name: /код из письма/i })

    await user.type(screen.getByLabelText(/^Код из письма/, { selector: 'input' }), '000000')
    await user.click(screen.getByRole('button', { name: 'Подтвердить email' }))

    expect(await screen.findByText('Code is invalid or expired')).toBeInTheDocument()
    expect(screen.getByRole('dialog', { name: /код из письма/i })).toBeInTheDocument()
    expect(screen.queryByText('Portfolio')).not.toBeInTheDocument()
  })

  it('redirects the old link page to the registration form', async () => {
    renderRoutes('/confirm-email')
    expect(await screen.findByRole('heading', { name: 'Создать аккаунт' })).toBeInTheDocument()
  })
})

describe('auth api code payloads', () => {
  it('posts email and code to the confirm endpoint', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          accessToken: 'token',
          tokenType: 'Bearer',
          expiresInSeconds: 3600,
          player: { playerId: 'p1', email: 'a@b.com', displayName: 'A', emailVerified: true },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
    )
    vi.stubGlobal('fetch', fetchMock)

    await confirmEmail('a@b.com', '123456')

    const [url, init] = fetchMock.mock.calls[0]
    expect(url).toBe('/api/auth/confirm')
    expect(init.method).toBe('POST')
    expect(JSON.parse(String(init.body))).toEqual({ email: 'a@b.com', code: '123456' })
  })

  it('posts the email to resend-verification as a query parameter', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetchMock)

    await resendVerification('a@b.com')

    const [url, init] = fetchMock.mock.calls[0]
    expect(url).toBe('/api/auth/resend-verification?email=a%40b.com')
    expect(init.method).toBe('POST')
  })
})