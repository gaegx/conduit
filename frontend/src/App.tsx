import { useCallback, useEffect, useRef, useState } from 'react'

import { apiClient, authTokenStorage, tokenExpired, UNAUTHORIZED_EVENT, type Connector } from './api/client'
import './App.css'
import { ConnectorSidebar } from './components/ConnectorSidebar'
import { LanguageSwitch } from './components/LanguageSwitch'
import { useLocale } from './i18n/locale-context'
import { ConnectorDetailPage } from './pages/ConnectorDetailPage'
import { ConnectorsPage } from './pages/ConnectorsPage'
import { LandingPage } from './pages/LandingPage'
import { LoginPage } from './pages/LoginPage'
import { RegisterPage } from './pages/RegisterPage'
import { ForgotPasswordPage } from './pages/ForgotPasswordPage'
import { ResetPasswordPage } from './pages/ResetPasswordPage'
import { VerifyPage } from './pages/VerifyPage'
import { publicAuthPath, type PublicAuthPath } from './auth/publicPath'

type PublicView = 'landing' | 'login' | 'register'

const NARROW_QUERY = '(max-width: 900px)'

function useNarrowViewport() {
  const [narrow, setNarrow] = useState(() =>
    typeof window !== 'undefined' ? window.matchMedia(NARROW_QUERY).matches : false,
  )

  useEffect(() => {
    const media = window.matchMedia(NARROW_QUERY)
    const sync = () => setNarrow(media.matches)
    sync()
    media.addEventListener('change', sync)
    return () => media.removeEventListener('change', sync)
  }, [])

  return narrow
}

function initialSession(): { token: string | null; expired: boolean } {
  const stored = authTokenStorage.get()
  if (stored && tokenExpired(stored)) {
    authTokenStorage.clear()
    return { token: null, expired: true }
  }
  return { token: stored, expired: false }
}

function capturePublicPath(): PublicAuthPath | null {
  const path = window.location.pathname
  const params = new URLSearchParams(window.location.search)
  const pendingConnector = params.get('connector')
  if (pendingConnector) {
    sessionStorage.setItem('conduit.pendingConnector', pendingConnector)
  }
  return publicAuthPath(path)
}

function leavePublicPath() {
  const path = window.location.pathname
  if (path === '/verify' || path === '/forgot-password' || path === '/reset' || window.location.search) {
    window.history.replaceState({}, '', '/')
  }
}

function App() {
  const { t, locale } = useLocale()
  const [boot] = useState(initialSession)
  const [publicPath, setPublicPath] = useState(capturePublicPath)
  const [token, setToken] = useState(boot.token)
  const [sessionExpired, setSessionExpired] = useState(boot.expired)
  const [selectedConnectorId, setSelectedConnectorId] = useState<string | null>(null)
  const [creating, setCreating] = useState(false)
  const [connectors, setConnectors] = useState<Connector[]>([])
  const [listError, setListError] = useState('')
  const [listLoading, setListLoading] = useState(() => Boolean(boot.token))
  const [listOpen, setListOpen] = useState(false)
  const [publicView, setPublicView] = useState<PublicView>(boot.expired ? 'login' : 'landing')
  const narrow = useNarrowViewport()
  const drawerOpen = narrow && listOpen
  const listTriggerRef = useRef<HTMLButtonElement>(null)
  const sidebarRef = useRef<HTMLElement>(null)

  const loadConnectors = useCallback(async () => {
    setListLoading(true)
    setListError('')
    try {
      const next = await apiClient.listConnectors()
      setConnectors(next)
      const pendingId = sessionStorage.getItem('conduit.pendingConnector')
      if (pendingId && next.some((connector) => connector.id === pendingId)) {
        sessionStorage.removeItem('conduit.pendingConnector')
        setSelectedConnectorId(pendingId)
        return
      }
      setSelectedConnectorId((current) => {
        if (current && next.some((connector) => connector.id === current)) {
          return current
        }
        return next[0]?.id ?? null
      })
    } catch (loadError) {
      setListError(loadError instanceof Error ? loadError.message : t('loadFailed'))
    } finally {
      setListLoading(false)
    }
  }, [t])

  useEffect(() => {
    if (!token) {
      return
    }
    void loadConnectors()
  }, [loadConnectors, token])

  useEffect(() => {
    function onUnauthorized() {
      authTokenStorage.clear()
      setSelectedConnectorId(null)
      setCreating(false)
      setConnectors([])
      setListOpen(false)
      setSessionExpired(true)
      setPublicView('login')
      setToken(null)
    }
    window.addEventListener(UNAUTHORIZED_EVENT, onUnauthorized)
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, onUnauthorized)
  }, [])

  const listWasOpen = useRef(false)
  useEffect(() => {
    if (listWasOpen.current && !drawerOpen) {
      listTriggerRef.current?.focus()
    }
    listWasOpen.current = drawerOpen
  }, [drawerOpen])

  useEffect(() => {
    if (!drawerOpen) {
      return
    }
    const sidebar = sidebarRef.current
    const focusTarget = sidebar?.querySelector<HTMLElement>('button, input')
    focusTarget?.focus()

    function onKey(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setListOpen(false)
        listTriggerRef.current?.focus()
      }
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [drawerOpen])

  useEffect(() => {
    const page = publicPath === 'verify'
      ? t('verifyTitle')
      : publicPath === 'forgot'
        ? t('forgotTitle')
        : publicPath === 'reset'
          ? t('resetTitle')
          : !token
            ? publicView === 'login'
              ? t('loginTitle')
              : publicView === 'register'
                ? t('registerTitle')
                : t('heroTitle')
            : creating || (!listLoading && connectors.length === 0)
              ? t('createConnector')
              : selectedConnectorId
                ? t('connectorDetail')
                : t('connectorsTitle')
    document.title = `${page} · ${t('product')}`
  }, [connectors.length, creating, listLoading, locale, publicPath, publicView, selectedConnectorId, t, token])

  function closeList() {
    setListOpen(false)
    listTriggerRef.current?.focus()
  }

  function selectConnector(id: string) {
    setCreating(false)
    setSelectedConnectorId(id)
    if (narrow) {
      closeList()
    }
  }

  function startCreate() {
    setCreating(true)
    if (narrow) {
      closeList()
    }
  }

  if (publicPath === 'verify') {
    return (
      <VerifyPage
        onSignIn={() => {
          leavePublicPath()
          setPublicPath(null)
          setPublicView('login')
        }}
        onBack={() => {
          leavePublicPath()
          setPublicPath(null)
          setPublicView(token ? publicView : 'landing')
        }}
      />
    )
  }

  if (publicPath === 'forgot') {
    return (
      <ForgotPasswordPage
        onSignIn={() => {
          leavePublicPath()
          setPublicPath(null)
          setPublicView('login')
        }}
        onBack={() => {
          leavePublicPath()
          setPublicPath(null)
          setPublicView(token ? publicView : 'landing')
        }}
      />
    )
  }

  if (publicPath === 'reset') {
    return (
      <ResetPasswordPage
        onSignIn={() => {
          leavePublicPath()
          authTokenStorage.clear()
          setToken(null)
          setPublicPath(null)
          setPublicView('login')
        }}
        onForgot={() => {
          window.history.replaceState({}, '', '/forgot-password')
          setPublicPath('forgot')
        }}
        onBack={() => {
          leavePublicPath()
          setPublicPath(null)
          setPublicView(token ? publicView : 'landing')
        }}
      />
    )
  }

  if (!token) {
    if (publicView === 'login') {
      return (
        <LoginPage
          notice={sessionExpired ? t('sessionExpired') : undefined}
          onLogin={(next) => {
            setSessionExpired(false)
            setListLoading(true)
            setToken(next)
          }}
          onBack={() => setPublicView('landing')}
          onRegister={() => setPublicView('register')}
          onForgot={() => {
            window.history.replaceState({}, '', '/forgot-password')
            setPublicPath('forgot')
          }}
        />
      )
    }
    if (publicView === 'register') {
      return (
        <RegisterPage
          onSignIn={() => setPublicView('login')}
          onBack={() => setPublicView('landing')}
        />
      )
    }
    return <LandingPage onSignIn={() => setPublicView('login')} />
  }

  const selected = connectors.find((connector) => connector.id === selectedConnectorId) ?? null
  const showCreate = creating || (!listLoading && connectors.length === 0)
  return (
    <div className="app-shell">
      <a className="skip-link" href="#content">
        {t('skip')}
      </a>
      <header className="app-header" inert={drawerOpen || undefined}>
        <div className="app-header-start">
          {narrow ? (
            <button
              ref={listTriggerRef}
              type="button"
              className="secondary"
              aria-expanded={listOpen}
              aria-controls="connector-sidebar"
              onClick={() => setListOpen(true)}
            >
              {t('connectorsTitle')}
            </button>
          ) : null}
          <button
            type="button"
            className="brand brand-button"
            onClick={() => {
              setCreating(false)
            }}
          >
            <img className="brand-mark" src="/favicon.svg" alt="" />
            <span>
              {t('product')}
              <small>{t('descriptor')}</small>
            </span>
          </button>
        </div>
        <div className="header-actions">
          <LanguageSwitch />
          <button
            type="button"
            className="secondary"
            onClick={() => {
              authTokenStorage.clear()
              setSelectedConnectorId(null)
              setCreating(false)
              setConnectors([])
              setListOpen(false)
              setPublicView('landing')
              setSessionExpired(false)
              setToken(null)
            }}
          >
            {t('signOut')}
          </button>
        </div>
      </header>

      <div className="console">
        {drawerOpen ? (
          <button
            type="button"
            className="console-backdrop"
            aria-label={t('closeList')}
            onClick={closeList}
          />
        ) : null}
        <aside
          ref={sidebarRef}
          id="connector-sidebar"
          className={drawerOpen ? 'console-sidebar is-open' : 'console-sidebar'}
          role={drawerOpen ? 'dialog' : undefined}
          aria-modal={drawerOpen ? true : undefined}
          aria-label={t('connectorList')}
          aria-hidden={narrow && !listOpen ? true : undefined}
          inert={narrow && !listOpen ? true : undefined}
        >
          <ConnectorSidebar
            connectors={connectors}
            selectedId={selectedConnectorId}
            creating={showCreate}
            loading={listLoading}
            error={listError}
            onSelect={selectConnector}
            onCreate={startCreate}
            onRefresh={() => void loadConnectors()}
            onClose={narrow ? closeList : undefined}
          />
        </aside>

        <div id="content" className="console-main" tabIndex={-1} inert={drawerOpen || undefined}>
          {showCreate ? (
            <ConnectorsPage
              canCancel={connectors.length > 0}
              onCancel={() => setCreating(false)}
              onCreated={(created) => {
                setConnectors((current) => [created, ...current.filter((item) => item.id !== created.id)])
                setSelectedConnectorId(created.id)
                setCreating(false)
              }}
            />
          ) : selected ? (
            <ConnectorDetailPage
              key={selected.id}
              connectorId={selected.id}
              onConnectorChanged={() => void loadConnectors()}
            />
          ) : (
            <main className="page page-operate">
              <h1>{t('connectorsTitle')}</h1>
              <p className="muted">{listLoading ? t('loading') : listError || t('selectConnector')}</p>
            </main>
          )}
        </div>
      </div>
    </div>
  )
}

export default App
