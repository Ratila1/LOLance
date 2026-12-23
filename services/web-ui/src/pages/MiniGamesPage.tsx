import { PageHero } from '@/components/layout/PageHero'
import { Ticker } from '@/components/layout/Ticker'
import { MiniGamesHub } from '@/components/minigames/MiniGamesHub'
import { ButtonLink } from '@/components/ui/Button'

export default function MiniGamesPage() {
  return (
    <>
      <PageHero
        label="Аккаунт / Мини игры"
        title="Мини игры"
        lead="Рулетка, апгрейдер и слоты 777 на настоящий биржевой счёт LOLance против System Treasury."
        tone="pink"
        aside={
          <ButtonLink to="/profile?tab=minigames" variant="secondary" size="sm">
            В профиль
          </ButtonLink>
        }
      />
      <Ticker compact />
      <div className="container page-pad--tall">
        <MiniGamesHub />
      </div>
    </>
  )
}
