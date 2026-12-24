import { useState } from 'react'
import { Dialog } from './Dialog'

export interface TourStep {
  title: string
  text: string
}

interface Props {
  open: boolean
  onClose: () => void
  title: string
  steps: TourStep[]
}

/** Короткий onboarding-тур в модальном окне (для мини-игр и уведомлений). */
export function FeatureTour({ open, onClose, title, steps }: Props) {
  const [step, setStep] = useState(0)
  const total = steps.length
  const current = steps[Math.min(step, total - 1)]
  const last = step >= total - 1

  const close = () => {
    setStep(0)
    onClose()
  }

  if (!open) return null

  return (
    <Dialog className="modal tour" labelledBy="feature-tour-title" onClose={close}>
      <div className="tour__head">
        <span className="tag">Шаг {step + 1} из {total}</span>
        <button type="button" className="modal__close" aria-label="Закрыть обучение" onClick={close}>
          ×
        </button>
      </div>
      <h2 id="feature-tour-title" className="section-title tour__title">{title}</h2>
      <div className="tour__illustration" aria-hidden="true">
        {steps.map((_, index) => (
          <span key={index} className={index === step ? 'is-active' : ''} />
        ))}
      </div>
      <h3 className="tour__step-title">{current?.title}</h3>
      <p className="tour__text">{current?.text}</p>
      <div className="tour__dots" aria-hidden="true">
        {steps.map((_, index) => (
          <span key={index} className={index === step ? 'is-active' : ''} />
        ))}
      </div>
      <div className="form__actions tour__actions">
        {step > 0 && (
          <button type="button" className="btn btn--sm" onClick={() => setStep((s) => s - 1)}>
            Назад
          </button>
        )}
        <button
          type="button"
          className="btn btn--primary btn--sm"
          onClick={() => (last ? close() : setStep((s) => s + 1))}
        >
          {last ? 'Понятно' : 'Далее'}
        </button>
      </div>
    </Dialog>
  )
}
