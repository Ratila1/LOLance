import { Route, Routes } from 'react-router-dom'
import { Layout } from './components/layout/Layout'
import HomePage from './pages/HomePage'
import LoginPage from './pages/LoginPage'
import RegisterPage from './pages/RegisterPage'
import ConfirmEmailPage from './pages/ConfirmEmailPage'
import ProfilePage from './pages/ProfilePage'
import MiniGamesPage from './pages/MiniGamesPage'
import AdminNotificationsPage from './pages/AdminNotificationsPage'
import SocialPage from './pages/SocialPage'
import PlaceholderPage from './pages/PlaceholderPage'
import HistoryPage from './pages/exchange/HistoryPage'
import MarketPage from './pages/exchange/MarketPage'
import MemeCardPage from './pages/exchange/MemeCardPage'
import OrdersPage from './pages/exchange/OrdersPage'
import PortfolioPage from './pages/exchange/PortfolioPage'
import TradePage from './pages/exchange/TradePage'
import WalletPage from './pages/WalletPage'
import { ExchangeProvider } from './store/ExchangeContext'
import { AuthProvider } from './store/AuthContext'
import { NotificationsProvider } from './store/NotificationsContext'

export default function App() {
  return (
    <AuthProvider>
      <ExchangeProvider>
        <NotificationsProvider>
          <Routes>
          <Route element={<Layout />}>
            <Route index element={<HomePage />} />
            <Route path="exchange" element={<MarketPage />} />
            <Route path="exchange/meme" element={<MemeCardPage />} />
            <Route path="exchange/meme/:id" element={<MemeCardPage />} />
            <Route path="exchange/trade" element={<TradePage />} />
            <Route path="exchange/portfolio" element={<PortfolioPage />} />
            <Route path="exchange/orders" element={<OrdersPage />} />
            <Route path="exchange/history" element={<HistoryPage />} />
            <Route path="login" element={<LoginPage />} />
            <Route path="register" element={<RegisterPage />} />
            <Route path="confirm-email" element={<ConfirmEmailPage />} />
            <Route path="social" element={<SocialPage />} />
            <Route path="profile" element={<ProfilePage />} />
            <Route path="minigames" element={<MiniGamesPage />} />
            <Route path="admin" element={<AdminNotificationsPage />} />
            <Route path="wallet" element={<WalletPage />} />
            <Route path="*" element={<PlaceholderPage label="404" title="Не найдено" lead="Такой страницы нет." />} />
          </Route>
        </Routes>
        </NotificationsProvider>
      </ExchangeProvider>
    </AuthProvider>
  )
}
