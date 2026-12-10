import { useEffect, useState } from 'react'
import { Link, NavLink, useLocation } from 'react-router-dom'
import { NAV_LINKS } from '@/data/memes'
import { CloseIcon, MenuIcon, TrendIcon, UserIcon } from '../ui/icons'

export function Header() {
  const [open, setOpen] = useState(false)
  const { pathname } = useLocation()

  // закрываем меню при переходе и по Escape
  useEffect(() => setOpen(false), [pathname])
  useEffect(() => {
    if (!open) return
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false)
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [open])

  const linkProps = (end: boolean) => ({ end, className: undefined })

  return (
    <header className="site-header">
      <div className="container site-header__inner">
        <Link to="/" className="logo" aria-label="МемИндекс — на главную">
          <span className="logo__mark"><TrendIcon /></span>
          <span className="logo__word">МемИндекс</span>
        </Link>

        <nav className="main-nav" aria-label="Основная навигация">
          <ul>
            {NAV_LINKS.map((l) => (
              <li key={l.to}><NavLink to={l.to} {...linkProps(l.end)}>{l.label}</NavLink></li>
            ))}
          </ul>
        </nav>

        <div className="site-header__actions">
          <Link to="/profile" className="btn profile-btn"><UserIcon className="btn__icon" />Профиль</Link>
        </div>

        <button
          type="button"
          className="menu-toggle"
          aria-expanded={open}
          aria-controls="mobile-menu"
          aria-label={open ? 'Закрыть меню' : 'Открыть меню'}
          onClick={() => setOpen((v) => !v)}
        >
          {open ? <CloseIcon width={22} height={22} /> : <MenuIcon width={22} height={22} />}
        </button>
      </div>

      <nav id="mobile-menu" className="mobile-menu" aria-label="Мобильная навигация" hidden={!open}>
        <ul>
          {NAV_LINKS.map((l) => (
            <li key={l.to}><NavLink to={l.to} end={l.end}>{l.label}</NavLink></li>
          ))}
        </ul>
        <Link to="/profile" className="btn"><UserIcon className="btn__icon" />Профиль</Link>
      </nav>
    </header>
  )
}
