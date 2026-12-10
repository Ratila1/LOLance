import { Route, Routes } from 'react-router-dom'
import { Layout } from './components/layout/Layout'
import HomePage from './pages/HomePage'
import PlaceholderPage from './pages/PlaceholderPage'
import HistoryPage from './pages/exchange/HistoryPage'
import MarketPage from './pages/exchange/MarketPage'
import MemeCardPage from './pages/exchange/MemeCardPage'
import OrdersPage from './pages/exchange/OrdersPage'
import PortfolioPage from './pages/exchange/PortfolioPage'
import TradePage from './pages/exchange/TradePage'
import { ExchangeProvider } from './store/ExchangeContext'

export default function App() {
  return (
    <ExchangeProvider>
      <Routes>
        <Route element={<Layout />}>
          <Route index element={<HomePage />} />
          <Route path="exchange" element={<MarketPage />} />
          <Route path="exchange/meme/:id" element={<MemeCardPage />} />
          <Route path="exchange/trade" element={<TradePage />} />
          <Route path="exchange/portfolio" element={<PortfolioPage />} />
          <Route path="exchange/orders" element={<OrdersPage />} />
          <Route path="exchange/history" element={<HistoryPage />} />
          <Route path="social" element={<PlaceholderPage label="Соцсеть / Мемы" title="Лента мемов" lead="Мемы, которые сообщество обсуждает прямо сейчас." tone="pink" />} />
          <Route path="profile" element={<PlaceholderPage label="11 / Аккаунт" title="Личный профиль" lead="Твои публикации, активность и коллекция." />} />
          <Route path="wallet" element={<PlaceholderPage label="12 / Аккаунт" title="Кошелёк" lead="Мемы, учебные монеты и история виртуальных сделок." />} />
          <Route path="*" element={<PlaceholderPage label="404" title="Не найдено" lead="Такой страницы нет." />} />
        </Route>
      </Routes>
    </ExchangeProvider>
  )
}
