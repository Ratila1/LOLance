// Демо-данные (фронтенд без бэкенда). Все значения — учебные, не реальные котировки.

export type MemeId = 'capy' | 'cat' | 'wait' | 'fsc'

export interface Meme {
  id: MemeId
  name: string
  ticker: string
  price: number
  change24h: number
  series: number[]
}

export const MEMES: Meme[] = [
  { id: 'capy', name: 'Капибара', ticker: 'CAPY', price: 128.4, change24h: 12.4, series: [3, 5, 4, 7, 6, 10, 9, 13, 14] },
  { id: 'cat', name: 'Кот в шоке', ticker: 'CAT', price: 96.2, change24h: 8.7, series: [4, 6, 5, 8, 7, 9, 10, 9, 13] },
  { id: 'wait', name: 'Ждун', ticker: 'WAIT', price: 54.8, change24h: -2.1, series: [10, 8, 11, 9, 9, 7, 8, 6, 4] },
  { id: 'fsc', name: 'Это фиаско', ticker: 'FSC', price: 37.5, change24h: 4.6, series: [4, 8, 6, 8, 7, 9, 8, 9, 12] },
]

export const MEME_OF_THE_DAY = MEMES[0]

export interface FeedPost {
  id: string
  kicker: string
  title: string
  text: string
  reactions: number
  comments: number
  image: string
  imageAlt: string
  tone: 'paper' | 'pink'
}

export const FEED_POSTS: FeedPost[] = [
  {
    id: 'capy-monday',
    kicker: 'Мем',
    title: 'Капибара пережила понедельник',
    text: 'Когда ничего не делал, но всё равно в плюсе.',
    reactions: 248,
    comments: 36,
    image: '/images/meme-capybara.webp',
    imageAlt: 'Капибара с мандарином на голове сидит на траве',
    tone: 'paper',
  },
  {
    id: 'cat-top',
    kicker: 'Новости',
    title: 'Кот в шоке снова в топе',
    text: 'За сутки мем поднялся на вторую строчку по росту.',
    reactions: 116,
    comments: 18,
    image: '/images/meme-cat.webp',
    imageAlt: 'Рыжий кот с удивлённо округлёнными глазами и открытым ртом',
    tone: 'pink',
  },
]

export const NAV_LINKS = [
  { to: '/', label: 'Главная', end: true },
  { to: '/exchange', label: 'Биржа', end: false },
  { to: '/social', label: 'Соцсеть', end: false },
] as const

export const getMeme = (id: string): Meme | undefined => MEMES.find((m) => m.id === id)

export const MEME_ABOUT: Record<MemeId, string> = {
  capy: 'Капибара в очках — символ спокойствия, даже когда рынок лихорадит.',
  cat: 'Кот с круглыми глазами реагирует на любые новости о курсах за вас.',
  wait: 'Ждун терпеливо ждёт своего часа: график у него спокойный и немного грустный.',
  fsc: 'Мем про момент, когда всё пошло не по плану, но смотреть на это всё равно интересно.',
}

/** Картинки есть не у всех мемов — для остальных показывается плитка-заглушка. */
export const MEME_IMAGES: Partial<Record<MemeId, { src: string; alt: string }>> = {
  capy: { src: '/images/hero-capybara.webp', alt: 'Капибара в розовых очках на поп-арт фоне' },
  cat: { src: '/images/meme-cat.webp', alt: 'Рыжий кот с удивлённым выражением морды' },
}
