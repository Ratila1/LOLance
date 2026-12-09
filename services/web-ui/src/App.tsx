import React from 'react'
import { BrowserRouter as Router, Routes, Route } from 'react-router-dom'
import { Header } from './components/Header'
import { HeroSection } from './components/HeroSection'
import { TickerStrip } from './components/TickerStrip'
import { PrimaryProductBlock } from './components/ModuleA'
import { CommunityContentBlock } from './components/ModuleB'
import { FeatureGrid } from './components/ModuleC'
import { Footer } from './components/Footer'

function App() {
  return (
    <Router>
      <div className="min-h-screen bg-[var(--color-cream)] text-[var(--color-plum)]">
        <Header />

        <main className="py-8">
          <Routes>
            <Route path="/" element={<HeroSection />} />
            <Route path="/features" element={<FeatureGrid />} />
            <Route path="/community" element={<CommunityContentBlock />} />
          </Routes>
        </main>

        <Footer />
      </div>
    </Router>
  )
}

export default App
