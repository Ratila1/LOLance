import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { MemeStage } from '@/components/ui/MemeStage'
import { Listbox } from '@/components/ui/Listbox'
import { FeatureTour } from '@/components/ui/FeatureTour'
import { ToastProvider, useToast } from '@/store/ToastContext'

function ListboxHarness() {
  const [value, setValue] = useState('a')
  return (
    <Listbox
      ariaLabel="Тестовый список"
      value={value}
      onChange={setValue}
      options={[
        { value: 'a', label: 'Альфа' },
        { value: 'b', label: 'Бета' },
      ]}
    />
  )
}

function ToastHarness() {
  const { push } = useToast()
  return <button type="button" onClick={() => push('Сохранено', { tone: 'success' })}>Показать тост</button>
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('MemeStage', () => {
  it('показывает мем в foreground и размытую копию-фон с aria-hidden', () => {
    render(<MemeStage src="/images/meme-cat.webp" alt="Кот в шоке" />)
    const foreground = screen.getByAltText('Кот в шоке')
    const backdrop = document.querySelector('.meme-stage__backdrop')
    expect(foreground).toHaveClass('meme-stage__image')
    expect(backdrop).toHaveAttribute('aria-hidden', 'true')
    expect(backdrop).toHaveAttribute('alt', '')
    expect(foreground.parentElement).toHaveClass('meme-stage')
  })

  it('показывает fallback, если картинки нет', () => {
    render(<MemeStage src="" alt="Пустой мем" fallback={<span>CAT</span>} />)
    expect(screen.getByRole('img', { name: 'Пустой мем' })).toHaveTextContent('CAT')
  })
})

describe('Listbox', () => {
  it('открывается по клику, выбирает опцию и закрывается', async () => {
    render(<ListboxHarness />)
    const trigger = screen.getByRole('button', { name: 'Тестовый список' })
    expect(trigger).toHaveAttribute('aria-expanded', 'false')
    await userEvent.click(trigger)
    expect(trigger).toHaveAttribute('aria-expanded', 'true')
    await userEvent.click(screen.getByRole('option', { name: 'Бета' }))
    expect(trigger).toHaveTextContent('Бета')
    expect(trigger).toHaveAttribute('aria-expanded', 'false')
  })

  it('поддерживает клавиатуру: ArrowDown и Enter', async () => {
    render(<ListboxHarness />)
    const trigger = screen.getByRole('button', { name: 'Тестовый список' })
    trigger.focus()
    await userEvent.keyboard('{ArrowDown}')
    expect(screen.getByRole('listbox')).toBeInTheDocument()
    await userEvent.keyboard('{ArrowDown}{Enter}')
    expect(trigger).toHaveTextContent('Бета')
  })
})

describe('ToastProvider', () => {
  it('показывает тост и закрывает его кнопкой', async () => {
    render(
      <ToastProvider>
        <ToastHarness />
      </ToastProvider>,
    )
    await userEvent.click(screen.getByRole('button', { name: 'Показать тост' }))
    expect(await screen.findByRole('status')).toHaveTextContent('Сохранено')
    await userEvent.click(screen.getByRole('button', { name: 'Закрыть уведомление' }))
    await waitFor(() => expect(screen.queryByRole('status')).not.toBeInTheDocument())
  })
})

describe('FeatureTour', () => {
  it('перелистывает шаги и закрывается на последнем', async () => {
    const onClose = vi.fn()
    render(
      <FeatureTour
        open
        onClose={onClose}
        title="Тур"
        steps={[
          { title: 'Шаг 1', text: 'Первый' },
          { title: 'Шаг 2', text: 'Второй' },
        ]}
      />,
    )
    expect(screen.getByText('Шаг 1')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Далее' }))
    expect(screen.getByText('Шаг 2')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Понятно' }))
    expect(onClose).toHaveBeenCalledTimes(1)
  })
})
