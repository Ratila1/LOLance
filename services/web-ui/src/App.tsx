import { lazy } from 'react'
import { Route, Routes } from 'react-router-dom'
import { Layout } from './components/layout/Layout'
import { ExchangeProvider } from './store/ExchangeContext'
import { AuthProvider } from './store/AuthContext'
import { NotificationsProvider } from './store/NotificationsContext'
import { ToastProvider } from './store/ToastContext'

const HomePage = lazy(() => import('./pages/HomePage'))
const LoginPage = lazy(() => import('./pages/LoginPage'))
const RegisterPage = lazy(() => import('./pages/RegisterPage'))
const ConfirmEmailPage = lazy(() => import('./pages/ConfirmEmailPage'))
const ProfilePage = lazy(() => import('./pages/ProfilePage'))
const MiniGamesPage = lazy(() => import('./pages/MiniGamesPage'))
const AdminNotificationsPage = lazy(() => import('./pages/AdminNotificationsPage'))
const SocialPage = lazy(() => import('./pages/SocialPage'))
const PlaceholderPage = lazy(() => import('./pages/PlaceholderPage'))
const HistoryPage = lazy(() => import('./pages/exchange/HistoryPage'))
const MarketPage = lazy(() => import('./pages/exchange/MarketPage'))
const MemeCardPage = lazy(() => import('./pages/exchange/MemeCardPage'))
const OrdersPage = lazy(() => import('./pages/exchange/OrdersPage'))
const PortfolioPage = lazy(() => import('./pages/exchange/PortfolioPage'))
const TradePage = lazy(() => import('./pages/exchange/TradePage'))
const WalletPage = lazy(() => import('./pages/WalletPage'))

export default function App() {
  return (
    <AuthProvider>
      <ToastProvider>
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
      </ToastProvider>
    </AuthProvider>
  )
}
