import { useEffect, useState } from 'react'

import { apiClient } from '../api/client'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { useLocale } from '../i18n/locale-context'

const verifyInFlight = new Map<string, Promise<void>>()
const verifiedTokens = new Set<string>()

function verifyOnce(token: string): Promise<void> {
  if (verifiedTokens.has(token)) {
    return Promise.resolve()
  }
  const existing = verifyInFlight.get(token)
  if (existing) {
    return existing
  }
  const pending = apiClient
    .verify(token)
    .then(() => {
      verifiedTokens.add(token)
    })
    .finally(() => {
      verifyInFlight.delete(token)
    })
  verifyInFlight.set(token, pending)
  return pending
}

type VerifyPageProps = {
  onSignIn: () => void
  onBack: () => void
}

export function VerifyPage({ onSignIn, onBack }: VerifyPageProps) {
  const { t } = useLocale()
  const [status, setStatus] = useState<'pending' | 'ok' | 'fail'>('pending')

  useEffect(() => {
    const token = new URLSearchParams(window.location.search).get('token')
    if (!token) {
      setStatus('fail')
      return
    }
    let cancelled = false
    void verifyOnce(token)
      .then(() => {
        if (!cancelled) {
          setStatus('ok')
        }
      })
      .catch(() => {
        if (!cancelled) {
          setStatus(verifiedTokens.has(token) ? 'ok' : 'fail')
        }
      })
    return () => {
      cancelled = true
    }
  }, [])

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
          <h1>{t('verifyTitle')}</h1>
          <p className="muted">{t('verifyLead')}</p>
          {status === 'pending' ? (
            <p className="muted" role="status">
              {t('verifying')}
            </p>
          ) : null}
          {status === 'ok' ? (
            <p className="muted" role="status">
              {t('verifySuccess')}
            </p>
          ) : null}
          {status === 'fail' ? (
            <p className="error" role="alert">
              {t('verifyFailure')}
            </p>
          ) : null}
          {status !== 'pending' ? (
            <button type="button" onClick={onSignIn}>
              {t('signIn')}
            </button>
          ) : null}
        </div>
      </main>
    </div>
  )
}
