import { type FormEvent, useEffect, useState } from 'react'

import { apiClient, type Connector } from '../api/client'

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

type ConnectorsPageProps = {
  onSelectConnector: (id: string) => void
}

export function ConnectorsPage({ onSelectConnector }: ConnectorsPageProps) {
  const [connectors, setConnectors] = useState<Connector[]>([])
  const [name, setName] = useState('Echo REST')
  const [manifestText, setManifestText] = useState(SAMPLE_MANIFEST_YAML)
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

  async function handleCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setIsCreating(true)
    try {
      const created = await apiClient.createConnectorFromYaml(name, manifestText)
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
          <label>
            Name
            <input value={name} onChange={(event) => setName(event.target.value)} />
          </label>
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
                </span>
              </button>
            ))}
          </div>
        </section>
      </section>
    </main>
  )
}
