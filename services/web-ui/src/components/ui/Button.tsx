import type { ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { ArrowRight, ArrowUpRight } from './icons'

interface ButtonLinkProps {
  to: string
  children: ReactNode
  variant?: 'primary' | 'secondary' | 'dark'
  size?: 'md' | 'sm'
  icon?: 'arrow' | 'arrow-up-right' | ReactNode
  className?: string
}

/** Кнопка-ссылка в стиле дизайн-системы (классы .btn в styles/components.css). */
export function ButtonLink({ to, children, variant = 'secondary', size = 'md', icon, className = '' }: ButtonLinkProps) {
  const cls = ['btn', variant === 'primary' && 'btn--primary', variant === 'dark' && 'btn--dark', size === 'sm' && 'btn--sm', className]
    .filter(Boolean)
    .join(' ')
  const iconNode =
    icon === 'arrow' ? <ArrowRight className="btn__icon" /> : icon === 'arrow-up-right' ? <ArrowUpRight className="btn__icon" /> : icon
  return (
    <Link to={to} className={cls}>
      {children}
      {iconNode}
    </Link>
  )
}
