import { type FormEvent, useState } from 'react'

import { apiClient } from '../api/client'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { useLocale } from '../i18n/locale-context'

type RegisterPageProps = {
  onSignIn: () => void
  onBack: () => void
}

export function RegisterPage({ onSignIn, onBack }: RegisterPageProps) {
  const { t, locale } = useLocale()
  const [username, setUsername] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [mailSent, setMailSent] = useState<boolean | null>(null)
  const [isSubmitting, setIsSubmitting] = useState(false)
  const [isResending, setIsResending] = useState(false)

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setIsSubmitting(true)
    try {
      const result = await apiClient.register(username, email, password, locale)
      setMailSent(result.mailSent)
    } catch {
      setError(t('registerFailed'))
    } finally {
      setIsSubmitting(false)
    }
  }

  async function handleResend() {
    setError('')
    setNotice('')
    setIsResending(true)
    try {
      await apiClient.resendVerification(email)
      setNotice(t('resendSent'))
    } catch {
      setError(t('resendFailed'))
    } finally {
      setIsResending(false)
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
        {mailSent === null ? (
          <form className="login-card form" onSubmit={handleSubmit}>
            <h1>{t('registerTitle')}</h1>
            <p className="muted">{t('registerLead')}</p>
            <label>
              {t('username')}
              <input
                name="username"
                autoComplete="username"
                autoCapitalize="none"
                autoCorrect="off"
                spellCheck={false}
                value={username}
                onChange={(event) => setUsername(event.target.value)}
                required
                minLength={3}
              />
            </label>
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
            <label>
              {t('password')}
              <input
                name="password"
                type="password"
                autoComplete="new-password"
                value={password}
                onChange={(event) => setPassword(event.target.value)}
                required
                minLength={10}
              />
            </label>
            {error ? (
              <p className="error" role="alert">
                {error}
              </p>
            ) : null}
            <button type="submit" disabled={isSubmitting}>
              {isSubmitting ? t('registering') : t('register')}
            </button>
            <button type="button" className="secondary" onClick={onSignIn}>
              {t('haveAccount')}
            </button>
          </form>
        ) : (
          <div className="login-card form">
            <h1>{t('registerTitle')}</h1>
            <p className="muted" role="status">
              {mailSent ? t('checkEmail') : t('mailNotSent')}
            </p>
            {notice ? (
              <p className="muted" role="status">
                {notice}
              </p>
            ) : null}
            {error ? (
              <p className="error" role="alert">
                {error}
              </p>
            ) : null}
            <button type="button" onClick={() => void handleResend()} disabled={isResending}>
              {isResending ? t('resending') : t('resend')}
            </button>
            <button type="button" className="secondary" onClick={onSignIn}>
              {t('haveAccount')}
            </button>
          </div>
        )}
      </main>
    </div>
  )
}
