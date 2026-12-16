import { Outlet, useLocation } from 'react-router-dom'
import { Footer } from './Footer'
import { Header } from './Header'

export function Layout() {
  const { pathname } = useLocation()
  return (
    <>
      <a href="#main" className="skip-link">К основному содержимому</a>
      <Header />
      {/* key перезапускает анимацию появления при смене страницы */}
      <main id="main" key={pathname} className="page-enter"><Outlet /></main>
      <Footer />
    </>
  )
}
