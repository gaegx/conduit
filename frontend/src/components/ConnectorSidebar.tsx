import { useMemo, useState } from 'react'

import type { Connector } from '../api/client'
import { useLocale } from '../i18n/locale-context'

type ConnectorSidebarProps = {
  connectors: Connector[]
  selectedId: string | null
  creating: boolean
  loading: boolean
  error: string
  onSelect: (id: string) => void
  onCreate: () => void
  onRefresh: () => void
  onClose?: () => void
}

export function ConnectorSidebar({
  connectors,
  selectedId,
  creating,
  loading,
  error,
  onSelect,
  onCreate,
  onRefresh,
  onClose,
}: ConnectorSidebarProps) {
  const { t } = useLocale()
  const [query, setQuery] = useState('')
  const filtered = useMemo(() => {
    const needle = query.trim().toLowerCase()
    if (!needle) {
      return connectors
    }
    return connectors.filter((connector) => connector.name.toLowerCase().includes(needle))
  }, [connectors, query])

  return (
    <div className="connector-sidebar">
      <div className="connector-sidebar-head">
        <h2>{t('connectorsTitle')}</h2>
        <div className="connector-sidebar-tools">
          <button type="button" className="secondary" onClick={onRefresh} disabled={loading}>
            {t('refresh')}
          </button>
          {onClose ? (
            <button type="button" className="secondary connector-sidebar-close" onClick={onClose}>
              {t('closeList')}
            </button>
          ) : null}
        </div>
      </div>

      <button type="button" className="connector-create" onClick={onCreate} aria-pressed={creating}>
        {t('createConnector')}
      </button>

      <label className="connector-search">
        {t('searchConnectors')}
        <input
          type="search"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          autoComplete="off"
        />
      </label>

      {error ? (
        <p className="error" role="alert">
          {error}
        </p>
      ) : null}
      {loading ? <p className="muted">{t('loading')}</p> : null}
      {!loading && connectors.length === 0 ? <p className="muted">{t('noConnectors')}</p> : null}
      {!loading && connectors.length > 0 && filtered.length === 0 ? (
        <p className="muted">{t('noMatches')}</p>
      ) : null}

      <nav aria-label={t('connectorList')}>
        <ul className="connector-nav">
          {filtered.map((connector) => {
            const selected = !creating && connector.id === selectedId
            return (
              <li key={connector.id}>
                <button
                  type="button"
                  className="connector-nav-item"
                  aria-current={selected ? 'true' : undefined}
                  onClick={() => onSelect(connector.id)}
                >
                  <strong>{connector.name}</strong>
                  <span>
                    v{connector.versionNumber} ·{' '}
                    {connector.packageKind === 'RESEARCH_DRAFT' ? t('kindDraft') : t('kindManifest')}
                  </span>
                </button>
              </li>
            )
          })}
        </ul>
      </nav>
    </div>
  )
}
