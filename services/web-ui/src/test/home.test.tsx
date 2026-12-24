import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import App from '@/App'

const renderAt = async (path = '/') => {
  const result = render(<MemoryRouter initialEntries={[path]}><App /></MemoryRouter>)
  await screen.findByRole('heading', { level: 1 })
  return result
}

beforeEach(() => {
  localStorage.setItem('lolance_demo', '1')
})

afterEach(() => {
  localStorage.removeItem('lolance_demo')
})

describe('HomePage', () => {
  it('renders hero, ticker, market and feed', async () => {
    await renderAt()
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(/Мемы тоже\s*растут!/)
    expect(screen.getByRole('link', { name: /Открыть биржу/ })).toHaveAttribute('href', '/exchange')
    expect(screen.getByRole('link', { name: 'Смотреть ленту' })).toHaveAttribute('href', '/social')
    expect(screen.getByRole('region', { name: /Сводка за 24 часа/ })).toHaveTextContent('CAPY')
    const table = screen.getByRole('table')
    expect(within(table).getAllByRole('row')).toHaveLength(5)
    expect(screen.getByAltText(/Капибара в розовых очках/)).toHaveAttribute('srcset', expect.stringContaining('hero-capybara-384.webp 384w'))
    expect(screen.getByAltText(/Капибара в розовых очках/)).toHaveAttribute('sizes')
    expect(screen.getByText('Это фиаско')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: /Лента\s*сообщества/ })).toBeInTheDocument()
    expect(screen.getByText('Виртуальные сделки. Без реальных денег.')).toBeInTheDocument()
  })

  it('marks current nav item and toggles mobile menu', async () => {
    await renderAt()
    const main = screen.getByRole('navigation', { name: 'Основная навигация' })
    expect(within(main).getByRole('link', { name: 'Главная' })).toHaveAttribute('aria-current', 'page')
    const toggle = screen.getByRole('button', { name: 'Открыть меню' })
    expect(toggle).toHaveAttribute('aria-expanded', 'false')
    await userEvent.click(toggle)
    expect(screen.getByRole('button', { name: 'Закрыть меню' })).toHaveAttribute('aria-expanded', 'true')
    await userEvent.keyboard('{Escape}')
    expect(screen.getByRole('button', { name: 'Открыть меню' })).toHaveAttribute('aria-expanded', 'false')
  })

  it('renders placeholder route', async () => {
    await renderAt('/exchange')
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Рынок мемов')
  })
})
