import { Component, type ErrorInfo, type ReactNode } from 'react'

interface Props {
  children: ReactNode
}

interface State {
  hasError: boolean
}

/** Ловит ошибки рендера, чтобы сбой одной страницы не ронял всё приложение. */
export class AppErrorBoundary extends Component<Props, State> {
  state: State = { hasError: false }

  static getDerivedStateFromError(): State {
    return { hasError: true }
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('App render error:', error, info.componentStack)
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="container section" role="alert">
          <p className="eyebrow">Сбой интерфейса</p>
          <h1 className="section-title">Что-то пошло не так</h1>
          <p className="muted mt-10">
            Страница не смогла отрисоваться. Попробуйте перезагрузить — данные аккаунта и биржи сохранятся.
          </p>
          <div className="form__actions mt-16">
            <button type="button" className="btn btn--primary" onClick={() => window.location.reload()}>
              Перезагрузить
            </button>
          </div>
        </div>
      )
    }
    return this.props.children
  }
}
