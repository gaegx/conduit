import { type FormEvent, useState } from 'react'

import { apiClient } from '../api/client'
import { resetFormError } from '../auth/resetForm'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { useLocale } from '../i18n/locale-context'

type ResetPasswordPageProps = {
  onSignIn: () => void
  onForgot: () => void
  onBack: () => void
}

export function ResetPasswordPage({ onSignIn, onForgot, onBack }: ResetPasswordPageProps) {
  const { t } = useLocale()
  const token = new URLSearchParams(window.location.search).get('token')
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [error, setError] = useState('')
  const [status, setStatus] = useState<'form' | 'ok' | 'fail'>(token ? 'form' : 'fail')
  const [isSubmitting, setIsSubmitting] = useState(false)

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const formError = resetFormError(password, confirmation)
    if (formError) {
      setError(t(formError))
      return
    }
    if (!token) {
      setStatus('fail')
      return
    }
    setError('')
    setIsSubmitting(true)
    try {
      await apiClient.resetPassword(token, password)
      setStatus('ok')
    } catch {
      setStatus('fail')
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
        <div className="login-card form">
          <h1>{t('resetTitle')}</h1>
          {status === 'form' ? (
            <form className="form" onSubmit={handleSubmit}>
              <p className="muted">{t('resetLead')}</p>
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
                  maxLength={72}
                />
              </label>
              <label>
                {t('resetConfirm')}
                <input
                  name="confirmation"
                  type="password"
                  autoComplete="new-password"
                  value={confirmation}
                  onChange={(event) => setConfirmation(event.target.value)}
                  required
                  minLength={10}
                  maxLength={72}
                />
              </label>
              {error ? (
                <p className="error" role="alert">
                  {error}
                </p>
              ) : null}
              <button type="submit" disabled={isSubmitting}>
                {isSubmitting ? t('resetSaving') : t('resetSubmit')}
              </button>
            </form>
          ) : null}
          {status === 'ok' ? (
            <>
              <p className="muted" role="status">
                {t('resetSuccess')}
              </p>
              <button type="button" onClick={onSignIn}>
                {t('signIn')}
              </button>
            </>
          ) : null}
          {status === 'fail' ? (
            <>
              <p className="error" role="alert">
                {t('resetFailure')}
              </p>
              <button type="button" onClick={onForgot}>
                {t('resetRequestAgain')}
              </button>
            </>
          ) : null}
        </div>
      </main>
    </div>
  )
}
