import { type FormEvent, useState } from 'react'

import { apiClient } from '../api/client'
import { authGate } from '../auth/authGate'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { useLocale } from '../i18n/locale-context'

type LoginPageProps = {
  notice?: string
  onLogin: (token: string) => void
  onBack: () => void
  onRegister: () => void
  onForgot: () => void
}

type LoginGate = 'form' | 'unverified' | 'emailRequired' | 'checkEmail'

export function LoginPage({ notice, onLogin, onBack, onRegister, onForgot }: LoginPageProps) {
  const { t, locale } = useLocale()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [email, setEmail] = useState('')
  const [error, setError] = useState('')
  const [resendNotice, setResendNotice] = useState('')
  const [gate, setGate] = useState<LoginGate>('form')
  const [mailSent, setMailSent] = useState(true)
  const [isSubmitting, setIsSubmitting] = useState(false)
  const [isResending, setIsResending] = useState(false)

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setResendNotice('')
    setIsSubmitting(true)
    try {
      const token = await apiClient.login(username, password)
      onLogin(token)
    } catch (loginError) {
      const nextGate = authGate(loginError)
      if (nextGate === 'unverified') {
        setGate('unverified')
      } else if (nextGate === 'emailRequired') {
        setGate('emailRequired')
      } else {
        setError(t('loginFailed'))
      }
    } finally {
      setIsSubmitting(false)
    }
  }

  async function handleBind(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setIsSubmitting(true)
    try {
      const result = await apiClient.bindEmail(username, password, email, locale)
      setMailSent(result.mailSent)
      setGate('checkEmail')
    } catch {
      setError(t('bindEmailFailed'))
    } finally {
      setIsSubmitting(false)
    }
  }

  async function resendTo(address: string) {
    setError('')
    setResendNotice('')
    setIsResending(true)
    try {
      await apiClient.resendVerification(address)
      setResendNotice(t('resendSent'))
    } catch {
      setError(t('resendFailed'))
    } finally {
      setIsResending(false)
    }
  }

  async function handleResend(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    await resendTo(email)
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
        {gate === 'emailRequired' ? (
          <form className="login-card form" onSubmit={handleBind}>
            <h1>{t('bindEmailTitle')}</h1>
            <p className="muted">{t('bindEmailLead')}</p>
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
              {isSubmitting ? t('bindingEmail') : t('bindEmail')}
            </button>
            <button type="button" className="secondary" onClick={onRegister}>
              {t('needAccount')}
            </button>
          </form>
        ) : gate === 'checkEmail' ? (
          <div className="login-card form">
            <h1>{t('loginTitle')}</h1>
            <p className="muted" role="status">
              {mailSent ? t('checkEmail') : t('mailNotSent')}
            </p>
            {resendNotice ? (
              <p className="muted" role="status">
                {resendNotice}
              </p>
            ) : null}
            {error ? (
              <p className="error" role="alert">
                {error}
              </p>
            ) : null}
            <button type="button" onClick={() => void resendTo(email)} disabled={isResending}>
              {isResending ? t('resending') : t('resend')}
            </button>
            <button
              type="button"
              className="secondary"
              onClick={() => {
                setGate('form')
                setError('')
                setResendNotice('')
              }}
            >
              {t('signIn')}
            </button>
          </div>
        ) : (
          <div className="login-card form">
            <form className="form" onSubmit={handleSubmit}>
              <h1>{t('loginTitle')}</h1>
              <p className="muted">{t('loginLead')}</p>
              {notice ? (
                <p className="error" role="status">
                  {notice}
                </p>
              ) : null}
              {gate === 'unverified' ? (
                <p className="error" role="status">
                  {t('unverifiedLogin')}
                </p>
              ) : null}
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
                />
              </label>
              <label>
                {t('password')}
                <input
                  name="password"
                  type="password"
                  autoComplete="current-password"
                  value={password}
                  onChange={(event) => setPassword(event.target.value)}
                  required
                />
              </label>
              {error && gate !== 'unverified' ? (
                <p className="error" role="alert">
                  {error}
                </p>
              ) : null}
              <button type="submit" disabled={isSubmitting}>
                {isSubmitting ? t('signingIn') : t('signIn')}
              </button>
              <button type="button" className="secondary" onClick={onRegister}>
                {t('needAccount')}
              </button>
              <button type="button" className="secondary" onClick={onForgot}>
                {t('forgotPassword')}
              </button>
            </form>
            {gate === 'unverified' ? (
              <form className="form" onSubmit={handleResend}>
                <p className="muted">{t('resendLead')}</p>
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
                {resendNotice ? (
                  <p className="muted" role="status">
                    {resendNotice}
                  </p>
                ) : null}
                {error ? (
                  <p className="error" role="alert">
                    {error}
                  </p>
                ) : null}
                <button type="submit" disabled={isResending}>
                  {isResending ? t('resending') : t('resend')}
                </button>
              </form>
            ) : null}
          </div>
        )}
      </main>
    </div>
  )
}
