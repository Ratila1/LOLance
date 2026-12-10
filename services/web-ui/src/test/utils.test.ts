import { changeDirection, formatChange, formatPrice } from '@/utils/format'

describe('format', () => {
  it('formats prices in virtual currency', () => {
    expect(formatPrice(128.4).replace(/\s/g, ' ')).toBe('128,40 М')
  })
  it('formats changes with sign', () => {
    expect(formatChange(12.4)).toBe('+12,4%')
    expect(formatChange(-2.1)).toBe('\u22122,1%')
  })
  it('detects direction', () => {
    expect(changeDirection(1)).toBe('up')
    expect(changeDirection(-1)).toBe('down')
    expect(changeDirection(0)).toBe('flat')
  })
})
