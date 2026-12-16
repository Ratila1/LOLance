/** @type {import('tailwindcss').Config} */
// Цвета, шрифты и тени берутся из CSS-переменных (src/styles/tokens.css),
// поэтому Tailwind-утилиты и дизайн-система всегда используют одни и те же значения.
export default {
  content: ['./index.html', './src/**/*.{js,ts,jsx,tsx}'],
  theme: {
    extend: {
      colors: {
        cream: 'var(--color-cream)',
        paper: 'var(--color-paper)',
        plum: 'var(--color-plum)',
        lavender: 'var(--color-lavender)',
        pink: 'var(--color-pink)',
        lime: 'var(--color-lime)',
        muted: 'var(--color-muted)',
        line: 'var(--color-line)',
        positive: 'var(--color-positive)',
        negative: 'var(--color-negative)',
      },
      fontFamily: {
        display: 'var(--font-display)',
        body: 'var(--font-body)',
        mono: 'var(--font-mono)',
      },
      boxShadow: {
        hard: 'var(--shadow-hard)',
        'hard-sm': 'var(--shadow-hard-small)',
      },
      maxWidth: { page: 'var(--page-max)' },
    },
  },
  corePlugins: { preflight: false, container: false }, // свой сброс стилей в src/styles/base.css
  plugins: [],
}
