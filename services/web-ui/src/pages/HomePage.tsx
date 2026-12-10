import { FeedCard } from '@/components/home/FeedCard'
import { HeroSection } from '@/components/home/HeroSection'
import { MarketCard } from '@/components/home/MarketCard'
import { Ticker } from '@/components/layout/Ticker'

export default function HomePage() {
  return (
    <>
      <HeroSection />
      <Ticker />
      <div className="container home-grid">
        <MarketCard />
        <FeedCard />
      </div>
    </>
  )
}
