# МемИндекс — web-ui

React 18 + TypeScript + Vite + Tailwind. Только фронтенд, демо-данные.

## Запуск
    npm install
    npm run dev        # разработка
    npm test           # Vitest + Testing Library
    npm run typecheck  # TypeScript
    npm run build      # продакшен-сборка в dist/

## Структура
- `src/styles/tokens.css` — ВСЕ цвета, шрифты, отступы, рамки, тени (меняйте значения только здесь).
- `src/styles/components.css` — дизайн-система: `.container`, `.band--*`, `.btn`, `.tag`, `.card`, `.stat-tile`,
  `.data-table`, `.tabs/.tab`, `.page-hero`, `.ticker`, шапка/подвал + стили главной.
- `src/components/ui` — кнопка-ссылка, иконки, спарклайн, плитка мема.
- `src/components/layout` — Header, Footer, Ticker, PageHero, Layout.
- `src/components/home` — HeroSection, MarketCard, FeedCard.
- `src/pages` — HomePage и PlaceholderPage (заготовка для биржи/соцсети/профиля).
- `src/data/memes.ts` — демо-данные.
- `public/images` — изображения, извлечённые из макета (webp).

## Новая страница
Используйте `<PageHero />`, `<Ticker compact />` и классы `.card`, `.card--pink`, `.data-table`, `.stat-tile`, `.tabs`
и добавьте маршрут в `src/App.tsx`.
