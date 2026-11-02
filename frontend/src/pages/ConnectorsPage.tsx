import { type FormEvent, useEffect, useState } from 'react'

import { apiClient, type Connector } from '../api/client'
import sampleOpenApi from '../fixtures/openweather-current.yaml?raw'

const SAMPLE_MANIFEST_YAML = `apiVersion: connector.diploma/v1
kind: Connector
metadata:
  id: echo-rest
  name: Echo REST
  version: "1"
spec:
  transport: http
  source:
    method: POST
    url: https://postman-echo.com/post
    headers:
      content-type: application/json
    body:
      message: "{{params.message}}"
  auth:
    type: none
  polling:
    interval: 5s
    timeout: 10s
  output:
    topic: connectors.echo
  map:
    eventType: ECHO_MESSAGE
    fields:
      message: "$.json.message"
`

type CreateMode = 'manifest' | 'research'

type ConnectorsPageProps = {
  onSelectConnector: (id: string) => void
}

export function ConnectorsPage({ onSelectConnector }: ConnectorsPageProps) {
  const [connectors, setConnectors] = useState<Connector[]>([])
  const [mode, setMode] = useState<CreateMode>('research')
  const [name, setName] = useState('OpenWeather Current')
  const [manifestText, setManifestText] = useState(SAMPLE_MANIFEST_YAML)
  const [openapiInline, setOpenapiInline] = useState(sampleOpenApi)
  const [userIntent, setUserIntent] = useState('Poll current weather for Moscow')
  const [cityHint, setCityHint] = useState('Moscow')
  const [secretRef, setSecretRef] = useState('OPENWEATHER_API_KEY')
  const [error, setError] = useState('')
  const [isLoading, setIsLoading] = useState(true)
  const [isCreating, setIsCreating] = useState(false)

  async function loadConnectors() {
    setIsLoading(true)
    setError('')
    try {
      setConnectors(await apiClient.listConnectors())
    } catch (loadError) {
      setError(loadError instanceof Error ? loadError.message : 'Failed to load connectors')
    } finally {
      setIsLoading(false)
    }
  }

  useEffect(() => {
    void loadConnectors()
  }, [])

  function switchMode(next: CreateMode) {
    setMode(next)
    setName(next === 'research' ? 'OpenWeather Current' : 'Echo REST')
  }

  async function handleCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setIsCreating(true)
    try {
      const created =
        mode === 'research'
          ? await apiClient.createConnectorFromResearch(name, {
              openapiInline,
              userIntent,
              paramsHints: cityHint.trim() ? { city: cityHint.trim() } : undefined,
              credentialsHints: secretRef.trim() ? { secretRef: secretRef.trim() } : undefined,
            })
          : await apiClient.createConnectorFromYaml(name, manifestText)
      setConnectors((current) => [created, ...current])
      onSelectConnector(created.id)
    } catch (createError) {
      setError(createError instanceof Error ? createError.message : 'Failed to create connector')
    } finally {
      setIsCreating(false)
    }
  }

  return (
    <main className="page">
      <section className="toolbar">
        <div>
          <p className="eyebrow">MVP control plane</p>
          <h1>Connectors</h1>
        </div>
        <button type="button" onClick={() => void loadConnectors()}>
          Refresh
        </button>
      </section>

      {error && <p className="error">{error}</p>}

      <section className="grid">
        <form className="card form" onSubmit={handleCreate}>
          <h2>Create connector</h2>
          <div className="actions">
            <button
              type="button"
              className={mode === 'research' ? undefined : 'secondary'}
              onClick={() => switchMode('research')}
            >
              From documentation
            </button>
            <button
              type="button"
              className={mode === 'manifest' ? undefined : 'secondary'}
              onClick={() => switchMode('manifest')}
            >
              From manifest YAML
            </button>
          </div>
          <label>
            Name
            <input value={name} onChange={(event) => setName(event.target.value)} />
          </label>

          {mode === 'research' ? (
            <>
              <p className="muted">
                Research builds a Manifest from OpenAPI. Sample intent omits polling interval so you
                can answer NEEDS_INPUT in the detail page.
              </p>
              <label>
                User intent
                <input value={userIntent} onChange={(event) => setUserIntent(event.target.value)} />
              </label>
              <label>
                City hint (params)
                <input value={cityHint} onChange={(event) => setCityHint(event.target.value)} />
              </label>
              <label>
                Auth secretRef
                <input value={secretRef} onChange={(event) => setSecretRef(event.target.value)} />
              </label>
              <label>
                OpenAPI (inline YAML)
                <textarea
                  rows={14}
                  value={openapiInline}
                  onChange={(event) => setOpenapiInline(event.target.value)}
                />
              </label>
              <button type="submit" disabled={isCreating}>
                {isCreating ? 'Creating...' : 'Create from documentation'}
              </button>
            </>
          ) : (
            <>
              <label>
                Manifest YAML (v1)
                <textarea
                  rows={18}
                  value={manifestText}
                  onChange={(event) => setManifestText(event.target.value)}
                />
              </label>
              <button type="submit" disabled={isCreating}>
                {isCreating ? 'Creating...' : 'Create from manifest'}
              </button>
            </>
          )}
        </form>

        <section className="card">
          <h2>Existing connectors</h2>
          {isLoading ? <p>Loading...</p> : null}
          {!isLoading && connectors.length === 0 ? <p>No connectors yet.</p> : null}
          <div className="list">
            {connectors.map((connector) => (
              <button
                className="list-item"
                key={connector.id}
                type="button"
                onClick={() => onSelectConnector(connector.id)}
              >
                <strong>{connector.name}</strong>
                <span>
                  v{connector.versionNumber} | {connector.status}
                  {connector.packageKind ? ` | ${connector.packageKind}` : ''}
                </span>
              </button>
            ))}
          </div>
        </section>
      </section>
    </main>
  )
}
