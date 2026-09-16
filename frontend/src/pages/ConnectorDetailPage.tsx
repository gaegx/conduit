import { useCallback, useEffect, useState } from 'react'

import {
  apiClient,
  authTokenStorage,
  type Connector,
  type Metric,
  type PipelineExecution,
  type PipelineStage,
} from '../api/client'
import { PipelineStrip } from '../components/PipelineStrip'
import { usePipelineSse } from '../hooks/usePipelineSse'

type ConnectorDetailPageProps = {
  connectorId: string
  onBack: () => void
}

type PipelineLog = {
  stage: string
  payload: unknown
}

export function ConnectorDetailPage({ connectorId, onBack }: ConnectorDetailPageProps) {
  const [connector, setConnector] = useState<Connector | null>(null)
  const [pipeline, setPipeline] = useState<PipelineExecution | null>(null)
  const [metrics, setMetrics] = useState<Metric[]>([])
  const [logs, setLogs] = useState<PipelineLog[]>([])
  const [error, setError] = useState('')
  const [sseError, setSseError] = useState('')
  const [isBusy, setIsBusy] = useState(false)

  const loadPipeline = useCallback(async () => {
    try {
      setPipeline(await apiClient.getPipeline(connectorId))
    } catch {
      setPipeline(null)
    }
  }, [connectorId])

  const loadDetail = useCallback(async () => {
    setError('')
    try {
      const fetchedConnector = await apiClient.getConnector(connectorId)
      setConnector(fetchedConnector)
      await loadPipeline()
    } catch (detailError) {
      setError(detailError instanceof Error ? detailError.message : 'Failed to load connector')
    }
  }, [connectorId, loadPipeline])

  useEffect(() => {
    void loadDetail()
  }, [loadDetail])

  useEffect(() => {
    if (!pipeline?.executionId) {
      setMetrics([])
      return
    }

    apiClient
      .metrics(pipeline.executionId)
      .then(setMetrics)
      .catch(() => setMetrics([]))
  }, [pipeline?.executionId])

  const handleStageUpdated = useCallback((stage: PipelineStage) => {
    setPipeline((current) => {
      if (!current) {
        return current
      }
      return {
        ...current,
        currentStage: stage.name,
        stages: current.stages.map((item) => (item.name === stage.name ? stage : item)),
      }
    })
  }, [])

  const handleExecutionFinished = useCallback((event: { executionId: string; status: string }) => {
    setPipeline((current) => (current ? { ...current, status: event.status } : current))
  }, [])

  const handleLogAppend = useCallback((event: PipelineLog) => {
    setLogs((current) => [event, ...current].slice(0, 20))
  }, [])

  usePipelineSse({
    executionId: pipeline?.executionId,
    token: authTokenStorage.get(),
    onStageUpdated: handleStageUpdated,
    onExecutionFinished: handleExecutionFinished,
    onLogAppend: handleLogAppend,
    onError: () => setSseError('Live updates disconnected. Refresh to reload the snapshot.'),
  })

  async function runAction(action: () => Promise<void>) {
    setIsBusy(true)
    setError('')
    try {
      await action()
      await loadDetail()
    } catch (actionError) {
      setError(actionError instanceof Error ? actionError.message : 'Action failed')
    } finally {
      setIsBusy(false)
    }
  }

  async function startPipeline() {
    await apiClient.startPipeline(connectorId)
  }

  async function approveDeploy() {
    if (!pipeline) {
      return
    }
    await apiClient.approve(connectorId, pipeline.executionId)
  }

  async function rollback() {
    if (!pipeline) {
      return
    }
    await apiClient.rollback(connectorId, pipeline.versionId)
  }

  const canApprove = pipeline?.status === 'WAITING_APPROVAL'
  const canRollback = Boolean(pipeline?.versionId)

  return (
    <main className="page">
      <section className="toolbar">
        <button type="button" onClick={onBack}>
          Back
        </button>
        <button type="button" onClick={() => void loadDetail()}>
          Refresh
        </button>
      </section>

      {error && <p className="error">{error}</p>}
      {sseError && <p className="warning">{sseError}</p>}

      <section className="card">
        <p className="eyebrow">Connector detail</p>
        <h1>{connector?.name ?? 'Loading connector...'}</h1>
        {connector && (
          <p>
            ID {connector.id} | v{connector.versionNumber} | {connector.status}
          </p>
        )}
        <div className="actions">
          <button type="button" disabled={isBusy} onClick={() => void runAction(startPipeline)}>
            Start pipeline
          </button>
          <button
            type="button"
            disabled={isBusy || !canApprove}
            onClick={() => void runAction(approveDeploy)}
          >
            Approve / Deploy
          </button>
          <button
            type="button"
            disabled={isBusy || !canRollback}
            onClick={() => void runAction(rollback)}
          >
            Rollback
          </button>
        </div>
      </section>

      <section className="card">
        <h2>Pipeline</h2>
        <PipelineStrip pipeline={pipeline} />
      </section>

      <section className="grid">
        <section className="card">
          <h2>Recent live logs</h2>
          {logs.length === 0 ? <p>No SSE log events yet.</p> : null}
          {logs.map((log, index) => (
            <pre key={`${log.stage}-${index}`}>{JSON.stringify(log, null, 2)}</pre>
          ))}
        </section>
        <section className="card">
          <h2>Analytics metrics</h2>
          {metrics.length === 0 ? <p>No metrics returned from analytics.</p> : null}
          {metrics.slice(0, 5).map((metric) => (
            <pre key={metric.eventId}>{JSON.stringify(metric, null, 2)}</pre>
          ))}
        </section>
      </section>
    </main>
  )
}
