import { describe, expect, it } from 'vitest'
import { render } from '@testing-library/react'
import { Sparkline } from '@/components/ui/Sparkline'
import { normalizeImageUrl } from '@/utils/images'

describe('frontend helpers', () => {
  it('renders a no-data placeholder for a sparkline without enough points', () => {
    const { container } = render(<Sparkline values={[100]} direction="up" label="Динамика" />)
    expect(container.querySelector('.sparkline--empty')).toBeTruthy()
  })

  it('renders a sparkline for a real series', () => {
    const { container } = render(<Sparkline values={[100, 101, 102]} direction="up" label="Динамика" />)
    expect(container.querySelector('.sparkline--empty')).toBeNull()
    expect(container.querySelector('svg.sparkline')).toBeTruthy()
  })

  it('normalizes meme image URLs to relative paths through the web origin', () => {
    expect(normalizeImageUrl('http://localhost:8080/api/v1/memes/abc/image')).toBe('/api/v1/memes/abc/image')
    expect(normalizeImageUrl('https://cdn.example.com/memes/abc.webp')).toBe('https://cdn.example.com/memes/abc.webp')
    expect(normalizeImageUrl(undefined)).toBeUndefined()
  })
})