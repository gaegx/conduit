import { type FormEvent, useState } from 'react'

import { apiClient } from '../api/client'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { useLocale } from '../i18n/locale-context'

type ForgotPasswordPageProps = {
  onSignIn: () => void
  onBack: () => void
}

export function ForgotPasswordPage({ onSignIn, onBack }: ForgotPasswordPageProps) {
  const { t, locale } = useLocale()
  const [email, setEmail] = useState('')
  const [error, setError] = useState('')
  const [sent, setSent] = useState(false)
  const [isSubmitting, setIsSubmitting] = useState(false)

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setIsSubmitting(true)
    try {
      await apiClient.forgotPassword(email, locale)
      setSent(true)
    } catch {
      setError(t('forgotFailed'))
    } finally {
      setIsSubmitting(false)
    }
  }

  return (
    <div className="site login-site">
      <a className="skip-link" href="#content">
        {t('skip')}
      </a>
      <header className="site-header">
        <button type="button" className="brand brand-button" onClick={onBack}>
          <img className="brand-mark" src="/favicon.svg" alt="" />
          <span>
            {t('product')}
            <small>{t('descriptor')}</small>
          </span>
        </button>
        <div className="header-actions">
          <LanguageSwitch />
          <button type="button" className="secondary" onClick={onBack}>
            {t('backToSite')}
          </button>
        </div>
      </header>
      <main id="content" className="login-main" tabIndex={-1}>
        {sent ? (
          <div className="login-card form">
            <h1>{t('forgotTitle')}</h1>
            <p className="muted" role="status">
              {t('forgotSent')}
            </p>
            <button type="button" onClick={onSignIn}>
              {t('signIn')}
            </button>
          </div>
        ) : (
          <form className="login-card form" onSubmit={handleSubmit}>
            <h1>{t('forgotTitle')}</h1>
            <p className="muted">{t('forgotLead')}</p>
            <label>
              {t('email')}
              <input
                name="email"
                type="email"
                autoComplete="email"
                spellCheck={false}
                value={email}
                onChange={(event) => setEmail(event.target.value)}
                required
              />
            </label>
            {error ? (
              <p className="error" role="alert">
                {error}
              </p>
            ) : null}
            <button type="submit" disabled={isSubmitting}>
              {isSubmitting ? t('forgotSending') : t('forgotSubmit')}
            </button>
            <button type="button" className="secondary" onClick={onSignIn}>
              {t('signIn')}
            </button>
          </form>
        )}
      </main>
    </div>
  )
}
