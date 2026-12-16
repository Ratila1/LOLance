import { useEffect, useState, type FormEvent } from 'react'
import { createMeme, type MemeApiItem } from '@/api/memes'
import { CloseIcon } from '@/components/ui/icons'

interface PublishMemeModalProps {
  onClose: () => void
  onCreated: (meme: MemeApiItem) => void
}

export function PublishMemeModal({ onClose, onCreated }: PublishMemeModalProps) {
  const [ticker, setTicker] = useState('')
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [imagePath, setImagePath] = useState('/images/meme-capybara.webp')
  const [contentType, setContentType] = useState('image/webp')
  const [tagsInput, setTagsInput] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [onClose])

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (!ticker.trim() || !title.trim() || !imagePath.trim()) {
      setError('Заполните тикер, заголовок и путь к изображению.')
      return
    }

    const tags = tagsInput
      .split(',')
      .map((t) => t.trim())
      .filter(Boolean)

    setSubmitting(true)
    setError(null)
    try {
      const created = await createMeme({
        ticker: ticker.trim().toUpperCase(),
        title: title.trim(),
        description: description.trim() || undefined,
        imagePath: imagePath.trim(),
        contentType,
        tags: tags.length > 0 ? tags : undefined,
      })
      onCreated(created)
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось опубликовать мем')
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div
      className="social-modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-labelledby="publish-meme-title"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose()
      }}
    >
      <div className="social-modal">
        <div className="social-modal__head">
          <div>
            <span className="tag">Соцсеть / Новый пост</span>
            <h2 id="publish-meme-title" className="section-title" style={{ marginTop: 8 }}>
              Опубликовать мем
            </h2>
          </div>
          <button
            type="button"
            className="btn btn--sm"
            aria-label="Закрыть окно"
            onClick={onClose}
          >
            <CloseIcon width={14} height={14} />
          </button>
        </div>

        <form className="social-form" onSubmit={handleSubmit}>
          <label>
            Тикер (до 16 символов)
            <input
              type="text"
              maxLength={16}
              placeholder="CAPY"
              value={ticker}
              onChange={(e) => setTicker(e.target.value)}
              required
            />
          </label>

          <label>
            Заголовок
            <input
              type="text"
              maxLength={255}
              placeholder="Капибара пережила понедельник"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              required
            />
          </label>

          <label>
            Описание
            <textarea
              rows={3}
              placeholder="Короткий комментарий или контекст мема"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
            />
          </label>

          <label>
            Путь к изображению (URL или путь в хранилище)
            <input
              type="text"
              maxLength={512}
              placeholder="/images/meme-capybara.webp"
              value={imagePath}
              onChange={(e) => setImagePath(e.target.value)}
              required
            />
          </label>

          <label>
            Тип файла
            <select
              value={contentType}
              onChange={(e) => setContentType(e.target.value)}
              style={{
                padding: '10px 12px',
                border: 'var(--border-strong)',
                background: 'var(--color-paper)',
                fontFamily: 'var(--font-body)',
                fontSize: '0.9rem',
              }}
            >
              <option value="image/webp">image/webp</option>
              <option value="image/png">image/png</option>
              <option value="image/jpeg">image/jpeg</option>
              <option value="image/gif">image/gif</option>
            </select>
          </label>

          <label>
            Теги (через запятую)
            <input
              type="text"
              placeholder="животные, понедельник, тренд"
              value={tagsInput}
              onChange={(e) => setTagsInput(e.target.value)}
            />
          </label>

          {error && <p className="social-status-banner">{error}</p>}

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10, marginTop: 4 }}>
            <button type="button" className="btn" onClick={onClose} disabled={submitting}>
              Отмена
            </button>
            <button type="submit" className="btn btn--primary" disabled={submitting}>
              {submitting ? 'Публикуем…' : 'Опубликовать'}
            </button>
          </div>
        </form>
      </div>
    </div>
  )
}
