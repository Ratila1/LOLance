import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

export default defineConfig({
  plugins: [react()],
  base: '/',
  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  server: {
    proxy: {
      '/graphql': {
        target: process.env.BFF_URL || 'http://localhost:8085',
        changeOrigin: true,
      },
      '/api/v1/memes': {
        target: process.env.MEME_SERVICE_URL || 'http://localhost:8080',
        changeOrigin: true,
      },
      '/api/quotes': {
        target: process.env.MARKET_DATA_URL || 'http://localhost:8083',
        changeOrigin: true,
      },
      '/api/candles': {
        target: process.env.MARKET_DATA_URL || 'http://localhost:8083',
        changeOrigin: true,
      },
      '/api/hype': {
        target: process.env.MARKET_DATA_URL || 'http://localhost:8083',
        changeOrigin: true,
      },
      '/api/analytics': {
        target: process.env.MARKET_DATA_URL || 'http://localhost:8083',
        changeOrigin: true,
      },
      '/api/leaderboard': {
        target: process.env.MARKET_DATA_URL || 'http://localhost:8083',
        changeOrigin: true,
      },
      '/api/subscriptions': {
        target: process.env.NOTIFICATION_URL || 'http://localhost:8084',
        changeOrigin: true,
      },
      '/api/telegram': {
        target: process.env.NOTIFICATION_URL || 'http://localhost:8084',
        changeOrigin: true,
      },
      '/api': {
        target: 'http://localhost:8081',
        changeOrigin: true,
      },
      '/admin/digest': {
        target: process.env.NOTIFICATION_URL || 'http://localhost:8084',
        changeOrigin: true,
      },
      '/admin/dlq': {
        target: process.env.NOTIFICATION_URL || 'http://localhost:8084',
        changeOrigin: true,
      },
      '/admin': {
        target: 'http://localhost:8081',
        changeOrigin: true,
      },
      '/internal': {
        target: 'http://localhost:8081',
        changeOrigin: true,
      },
    },
  },
})
