/* Test setup file */
import '@testing-library/jest-dom'
import { configure } from '@testing-library/react'

// Страницы грузятся лениво (React.lazy): первому рендеру в jsdom нужно больше времени.
configure({ asyncUtilTimeout: 5000 })

if (typeof window !== 'undefined' && (!window.localStorage || typeof window.localStorage.getItem !== 'function')) {
  const store = new Map<string, string>()
  const memoryStorage: Storage = {
    get length() {
      return store.size
    },
    clear() {
      store.clear()
    },
    getItem(key: string) {
      return store.get(key) ?? null
    },
    key(index: number) {
      return Array.from(store.keys())[index] ?? null
    },
    removeItem(key: string) {
      store.delete(key)
    },
    setItem(key: string, value: string) {
      store.set(key, String(value))
    },
  }
  Object.defineProperty(window, 'localStorage', { value: memoryStorage, configurable: true })
  Object.defineProperty(globalThis, 'localStorage', { value: memoryStorage, configurable: true })
}
