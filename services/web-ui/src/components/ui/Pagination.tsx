export type PaginationItem = number | 'ellipsis-start' | 'ellipsis-end'

/**
 * Номера страниц для панели пагинации: первая, последняя и окно вокруг текущей.
 * Между далёкими номерами ставится многоточие.
 */
export function paginationItems(page: number, pageCount: number): PaginationItem[] {
  if (pageCount <= 0) return []
  if (pageCount <= 7) return Array.from({ length: pageCount }, (_, index) => index + 1)

  const start = Math.max(2, page - 1)
  const end = Math.min(pageCount - 1, page + 1)
  const items: PaginationItem[] = [1]
  if (start > 2) items.push('ellipsis-start')
  for (let current = start; current <= end; current += 1) items.push(current)
  if (end < pageCount - 1) items.push('ellipsis-end')
  items.push(pageCount)
  return items
}

interface PaginationProps {
  page: number
  pageCount: number
  onPageChange: (page: number) => void
  label?: string
}

/** Переключатель страниц списка. Скрывается, когда всё помещается на одну страницу. */
export function Pagination({ page, pageCount, onPageChange, label = 'Страницы' }: PaginationProps) {
  if (pageCount <= 1) return null

  return (
    <nav className="pagination" aria-label={label}>
      <button
        type="button"
        className="pagination__btn pagination__btn--nav"
        onClick={() => onPageChange(page - 1)}
        disabled={page <= 1}
        aria-label="Предыдущая страница"
      >
        ← Назад
      </button>
      <div className="pagination__pages">
        {paginationItems(page, pageCount).map((item) =>
          typeof item === 'number' ? (
            <button
              key={item}
              type="button"
              className="pagination__btn"
              aria-label={`Страница ${item}`}
              aria-current={item === page ? 'page' : undefined}
              onClick={() => onPageChange(item)}
            >
              {item}
            </button>
          ) : (
            <span key={item} className="pagination__gap" aria-hidden="true">
              …
            </span>
          ),
        )}
      </div>
      <button
        type="button"
        className="pagination__btn pagination__btn--nav"
        onClick={() => onPageChange(page + 1)}
        disabled={page >= pageCount}
        aria-label="Следующая страница"
      >
        Вперёд →
      </button>
    </nav>
  )
}
