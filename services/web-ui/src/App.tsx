import { Route, Routes } from 'react-router-dom'
import { Layout } from './components/layout/Layout'
import HomePage from './pages/HomePage'
import PlaceholderPage from './pages/PlaceholderPage'

export default function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<HomePage />} />
        <Route path="exchange" element={<PlaceholderPage label="01 / Биржа" title="Рынок мемов" lead="Следите за котировками и находите мемы, которые обсуждают сейчас." />} />
        <Route path="social" element={<PlaceholderPage label="Соцсеть / Мемы" title="Лента мемов" lead="Мемы, которые сообщество обсуждает прямо сейчас." tone="pink" />} />
        <Route path="profile" element={<PlaceholderPage label="11 / Аккаунт" title="Личный профиль" lead="Твои публикации, активность и коллекция." />} />
        <Route path="*" element={<PlaceholderPage label="404" title="Не найдено" lead="Такой страницы нет." />} />
      </Route>
    </Routes>
  )
}
