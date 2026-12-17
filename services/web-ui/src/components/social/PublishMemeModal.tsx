import { useEffect, useRef, useState, type DragEvent, type FormEvent } from 'react'
import { createMeme, type MemeApiItem } from '@/api/memes'
import { CloseIcon } from '@/components/ui/icons'

interface PublishMemeModalProps {
  onClose: () => void
  onCreated: (meme: MemeApiItem) => void
}

const ACCEPTED_TYPES = new Set(['image/webp', 'image/png', 'image/jpeg', 'image/gif'])
const MAX_FILE_SIZE_BYTES = 5 * 1024 * 1024

function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} Б`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} КБ`
  return `${(bytes / (1024 * 1024)).toFixed(2)} МБ`
}

function readFileAsDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        resolve(reader.result)
      } else {
        reject(new Error('Не удалось прочитать файл'))
      }
    }
    reader.onerror = () => reject(new Error('Не удалось прочитать файл'))
    reader.readAsDataURL(file)
  })
}

export function PublishMemeModal({ onClose, onCreated }: PublishMemeModalProps) {
  const [ticker, setTicker] = useState('')
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [manualMode, setManualMode] = useState(false)
  const [imagePath, setImagePath] = useState('')
  const [contentType, setContentType] = useState('image/webp')
  const [fileSizeBytes, setFileSizeBytes] = useState<number | undefined>(undefined)
  const [imageBase64, setImageBase64] = useState<string | undefined>(undefined)
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)
  const [dragActive, setDragActive] = useState(false)
  const [tagsInput, setTagsInput] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const fileInputRef = useRef<HTMLInputElement | null>(null)

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [onClose])

  async function handleFileSelect(file: File | undefined) {
    if (!file) return
    if (!ACCEPTED_TYPES.has(file.type)) {
      setError('Поддерживаются только изображения WebP, PNG, JPEG или GIF.')
      return
    }
    if (file.size > MAX_FILE_SIZE_BYTES) {
      setError('Файл слишком большой: максимум 5 МБ.')
      return
    }

    setError(null)
    try {
      const dataUrl = await readFileAsDataUrl(file)
      const commaIdx = dataUrl.indexOf(',')
      const base64 = commaIdx >= 0 ? dataUrl.slice(commaIdx + 1) : dataUrl
      setImageBase64(base64)
      setPreviewUrl(dataUrl)
      setImagePath(file.name)
      setContentType(file.type)
      setFileSizeBytes(file.size)
      setManualMode(false)
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Не удалось загрузить файл')
    }
  }

  function clearSelectedFile() {
    setImageBase64(undefined)
    setPreviewUrl(null)
    setImagePath('')
    setFileSizeBytes(undefined)
    setContentType('image/webp')
    if (fileInputRef.current) {
      fileInputRef.current.value = ''
    }
  }

  function handleDrop(e: DragEvent<HTMLDivElement>) {
    e.preventDefault()
    e.stopPropagation()
    setDragActive(false)
    const file = e.dataTransfer.files?.[0]
    void handleFileSelect(file)
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (!ticker.trim() || !title.trim() || (!imageBase64 && !imagePath.trim())) {
      setError('Заполните тикер, заголовок и выберите изображение.')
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
        fileSizeBytes,
        tags: tags.length > 0 ? tags : undefined,
        imageBase64,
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

          <div style={{ display: 'grid', gap: 8 }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
              <span style={{ fontSize: '0.82rem', fontWeight: 700 }}>Изображение мема</span>
              <button
                type="button"
                className="btn btn--sm"
                onClick={() => {
                  setManualMode((prev) => !prev)
                  setError(null)
                }}
              >
                {manualMode ? 'Загрузить файлом' : 'Указать путь вручную'}
              </button>
            </div>

            {!manualMode ? (
              <>
                <input
                  ref={fileInputRef}
                  data-testid="meme-file-input"
                  type="file"
                  accept="image/webp,image/png,image/jpeg,image/gif"
                  style={{ display: 'none' }}
                  onChange={(e) => void handleFileSelect(e.target.files?.[0])}
                />

                {!previewUrl ? (
                  <div
                    role="button"
                    tabIndex={0}
                    data-testid="meme-dropzone"
                    className={`social-dropzone ${dragActive ? 'social-dropzone--active' : ''}`}
                    onClick={() => fileInputRef.current?.click()}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault()
                        fileInputRef.current?.click()
                      }
                    }}
                    onDragOver={(e) => {
                      e.preventDefault()
                      e.stopPropagation()
                      setDragActive(true)
                    }}
                    onDragLeave={(e) => {
                      e.preventDefault()
                      e.stopPropagation()
                      setDragActive(false)
                    }}
                    onDrop={handleDrop}
                  >
                    <p className="social-dropzone__title">
                      Перетащите картинку сюда или нажмите для выбора
                    </p>
                    <p className="social-dropzone__hint">
                      WebP, PNG, JPEG или GIF до 5 МБ
                    </p>
                  </div>
                ) : (
                  <div className="social-dropzone__preview">
                    <img src={previewUrl} alt="Предпросмотр мема" className="social-dropzone__thumb" />
                    <div className="social-dropzone__meta">
                      <p className="social-dropzone__filename">{imagePath}</p>
                      <p className="social-dropzone__hint">
                        {contentType}
                        {fileSizeBytes !== undefined ? ` · ${formatFileSize(fileSizeBytes)}` : ''}
                      </p>
                    </div>
                    <div className="social-dropzone__actions">
                      <button
                        type="button"
                        className="btn btn--sm"
                        onClick={() => fileInputRef.current?.click()}
                      >
                        Заменить
                      </button>
                      <button
                        type="button"
                        className="btn btn--sm"
                        onClick={clearSelectedFile}
                      >
                        Убрать
                      </button>
                    </div>
                  </div>
                )}
              </>
            ) : (
              <div style={{ display: 'grid', gap: 10 }}>
                <label>
                  Путь к изображению (URL или путь в хранилище)
                  <input
                    type="text"
                    maxLength={512}
                    placeholder="/images/meme-capybara.webp"
                    value={imagePath}
                    onChange={(e) => {
                      setImagePath(e.target.value)
                      setImageBase64(undefined)
                      setPreviewUrl(null)
                      setFileSizeBytes(undefined)
                    }}
                    required={manualMode}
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
              </div>
            )}
          </div>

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

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10, marginTop: 6 }}>
            <button type="button" className="btn" onClick={onClose}>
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
