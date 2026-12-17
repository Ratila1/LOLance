import { Link } from 'react-router-dom'

export function Footer() {
  return (
    <footer className="site-footer">
      <div className="container site-footer__inner">
        <p><strong>LOLance</strong> <span className="site-footer__muted">/</span> <strong>Учебный проект</strong></p>
        <p style={{ display: 'flex', flexWrap: 'wrap', gap: 12, alignItems: 'center' }}>
          <span className="site-footer__muted">Виртуальные сделки. Без реальных денег.</span>
          <Link to="/admin" className="text-link">Админ-панель</Link>
        </p>
      </div>
    </footer>
  )
}
