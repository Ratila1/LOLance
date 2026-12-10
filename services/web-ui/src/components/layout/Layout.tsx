import { Outlet } from 'react-router-dom'
import { Footer } from './Footer'
import { Header } from './Header'

export function Layout() {
  return (
    <>
      <a href="#main" className="skip-link">К основному содержимому</a>
      <Header />
      <main id="main"><Outlet /></main>
      <Footer />
    </>
  )
}
