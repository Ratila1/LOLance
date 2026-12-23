import { useRef } from 'react'

interface Props {
  id: string
  value: string
  onChange: (next: string) => void
  autoFocus?: boolean
  invalid?: boolean
  labelledBy?: string
}

/** Визуальные 6 ячеек OTP поверх одного доступного input (вставка, клавиатура, форм-контрол). */
export function OtpInput({ id, value, onChange, autoFocus, invalid, labelledBy }: Props) {
  const inputRef = useRef<HTMLInputElement>(null)
  const digits = Array.from({ length: 6 }, (_, i) => value[i] ?? '')
  const activeIndex = Math.min(value.length, 5)

  return (
    <div
      className={`otp${invalid ? ' otp--invalid' : ''}`}
      onClick={() => inputRef.current?.focus()}
    >
      <div className="otp__cells" aria-hidden="true">
        {digits.map((digit, index) => (
          <span
            key={index}
            className={`otp__cell${digit ? ' is-filled' : ''}${index === activeIndex ? ' is-active' : ''}`}
          >
            {digit}
          </span>
        ))}
      </div>
      <input
        ref={inputRef}
        id={id}
        className="otp__input"
        type="text"
        name="code"
        inputMode="numeric"
        autoComplete="one-time-code"
        placeholder="123 456"
        value={value}
        onChange={(event) => onChange(event.target.value.replace(/\D/g, '').slice(0, 6))}
        autoFocus={autoFocus}
        aria-label="Код из письма"
        aria-labelledby={labelledBy}
        required
      />
    </div>
  )
}
