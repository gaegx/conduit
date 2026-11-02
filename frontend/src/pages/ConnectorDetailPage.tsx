import { type FormEvent, useCallback, useEffect, useState } from 'react'

import {
  apiClient,
  authTokenStorage,
  type Connector,
  type Metric,
  type PipelineExecution,
  type PipelineStage,
  type ResearchQuestion,
  type ResearchResult,
} from '../api/client'
import { MetricsSummary } from '../components/MetricsSummary'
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

function questionsFromResearch(research: ResearchResult | null | undefined): ResearchQuestion[] {
  if (!research?.questions || !Array.isArray(research.questions)) {
    return []
  }
  return research.questions
}

export function ConnectorDetailPage({ connectorId, onBack }: ConnectorDetailPageProps) {
  const [connector, setConnector] = useState<Connector | null>(null)
  const [pipeline, setPipeline] = useState<PipelineExecution | null>(null)
  const [metrics, setMetrics] = useState<Metric[]>([])
  const [logs, setLogs] = useState<PipelineLog[]>([])
  const [answers, setAnswers] = useState<Record<string, string>>({})
  const [error, setError] = useState('')
  const [sseError, setSseError] = useState('')
  const [isBusy, setIsBusy] = useState(false)

  const loadPipeline = useCallback(async () => {
    try {
      const next = await apiClient.getPipeline(connectorId)
      setPipeline(next)
      const qs = questionsFromResearch(next.research)
      if (qs.length > 0) {
        setAnswers((current) => {
          const seeded: Record<string, string> = { ...current }
          for (const question of qs) {
            const key = question.target?.field || question.id
            if (!(key in seeded)) {
              seeded[key] = question.suggestedAnswers?.[0] ?? ''
            }
          }
          return seeded
        })
      }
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
    if (stage.name === 'RESEARCH' && stage.status === 'SUCCESS') {
      void loadDetail()
    }
  }, [loadDetail])

  const handleExecutionFinished = useCallback((event: { executionId: string; status: string }) => {
    setPipeline((current) => (current ? { ...current, status: event.status } : current))
  }, [])

  const handleExecutionUpdated = useCallback((event: { executionId: string; status: string }) => {
    setPipeline((current) => (current ? { ...current, status: event.status } : current))
    if (event.status === 'WAITING_INPUT' || event.status === 'RUNNING') {
      void loadDetail()
    }
  }, [loadDetail])

  const handleResearchNeedsInput = useCallback((payload: ResearchResult) => {
    setPipeline((current) =>
      current
        ? {
            ...current,
            status: 'WAITING_INPUT',
            currentStage: 'RESEARCH',
            research: payload,
          }
        : current,
    )
    const qs = questionsFromResearch(payload)
    setAnswers((current) => {
      const seeded: Record<string, string> = { ...current }
      for (const question of qs) {
        const key = question.target?.field || question.id
        if (!(key in seeded)) {
          seeded[key] = question.suggestedAnswers?.[0] ?? (question.gap === 'POLLING_INTERVAL' ? '60s' : '')
        }
      }
      return seeded
    })
  }, [])

  const handleLogAppend = useCallback((event: PipelineLog) => {
    setLogs((current) => [event, ...current].slice(0, 20))
  }, [])

  usePipelineSse({
    executionId: pipeline?.executionId,
    token: authTokenStorage.get(),
    onStageUpdated: handleStageUpdated,
    onExecutionFinished: handleExecutionFinished,
    onExecutionUpdated: handleExecutionUpdated,
    onResearchNeedsInput: handleResearchNeedsInput,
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

  async function submitAnswers(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const questions = questionsFromResearch(pipeline?.research)
    const payload: Record<string, string> = {}
    for (const question of questions) {
      const key = question.target?.field || question.id
      const value = (answers[key] ?? '').trim()
      if (question.required && !value) {
        setError(`Answer required: ${question.prompt}`)
        return
      }
      if (value) {
        payload[key] = value
      }
    }
    await runAction(async () => {
      await apiClient.submitResearchAnswers(connectorId, payload)
    })
  }

  const canApprove = pipeline?.status === 'WAITING_APPROVAL'
  const canRollback = Boolean(pipeline?.versionId)
  const waitingInput = pipeline?.status === 'WAITING_INPUT'
  const researchQuestions = questionsFromResearch(pipeline?.research)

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
            {connector.packageKind ? ` | ${connector.packageKind}` : ''}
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

      <section className="card">
        <h2>Manifest</h2>
        {connector?.packageKind === 'RESEARCH_DRAFT' ? (
          <p className="muted">
            Draft placeholder until Research finishes SUCCESS. Refresh after RESEARCH completes.
          </p>
        ) : (
          <p className="muted">
            Current version artifact
            {connector?.contentDigest ? ` · ${connector.contentDigest}` : ''}
          </p>
        )}
        {pipeline?.research?.manifestYaml ? (
          <pre>{pipeline.research.manifestYaml}</pre>
        ) : connector?.manifest ? (
          <pre>{JSON.stringify(connector.manifest, null, 2)}</pre>
        ) : (
          <p>No manifest loaded yet.</p>
        )}
      </section>

      {waitingInput && researchQuestions.length > 0 ? (
        <section className="card">
          <h2>Research needs input</h2>
          <p className="muted">
            Answer the gaps below to continue RESEARCH (max 3 rounds). Suggested sample: polling{' '}
            <code>60s</code>.
          </p>
          {pipeline?.research?.warnings && pipeline.research.warnings.length > 0 ? (
            <ul>
              {pipeline.research.warnings.map((warning) => (
                <li key={warning}>{warning}</li>
              ))}
            </ul>
          ) : null}
          <form className="form" onSubmit={(event) => void submitAnswers(event)}>
            {researchQuestions.map((question) => {
              const key = question.target?.field || question.id
              return (
                <label key={question.id}>
                  <span>
                    [{question.gap}] {question.prompt}
                    {question.required ? ' *' : ''}
                  </span>
                  {question.kind === 'choice' && question.options ? (
                    <select
                      value={answers[key] ?? ''}
                      onChange={(event) =>
                        setAnswers((current) => ({ ...current, [key]: event.target.value }))
                      }
                    >
                      <option value="">Select…</option>
                      {question.options.map((option) => (
                        <option key={option} value={option}>
                          {option}
                        </option>
                      ))}
                    </select>
                  ) : (
                    <input
                      value={answers[key] ?? ''}
                      placeholder={question.suggestedAnswers?.[0] ?? question.target?.field}
                      onChange={(event) =>
                        setAnswers((current) => ({ ...current, [key]: event.target.value }))
                      }
                    />
                  )}
                </label>
              )
            })}
            <button type="submit" disabled={isBusy}>
              {isBusy ? 'Submitting…' : 'Submit answers'}
            </button>
          </form>
        </section>
      ) : null}

      <section className="card">
        <h2>Performance & tokens</h2>
        <p className="muted">
          Live snapshot for this execution. Full history and logs live in Grafana (ClickHouse + Loki).
        </p>
        <MetricsSummary
          metrics={metrics}
          executionId={pipeline?.executionId}
          connectorId={connectorId}
        />
      </section>

      <section className="card">
        <h2>Recent live logs (SSE)</h2>
        <p className="muted">Short window from platform SSE. Use Grafana · Loki for durable service logs.</p>
        {logs.length === 0 ? <p>No SSE log events yet.</p> : null}
        {logs.map((log, index) => (
          <pre key={`${log.stage}-${index}`}>{JSON.stringify(log, null, 2)}</pre>
        ))}
      </section>
    </main>
  )
}
