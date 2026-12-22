import { type FormEvent, type KeyboardEvent, useCallback, useEffect, useMemo, useRef, useState } from 'react'

import {
  apiClient,
  authTokenStorage,
  type Connector,
  type ConnectorChat,
  type ConnectorSecrets,
  type ConnectorVersion,
  type Metric,
  type PipelineExecution,
  type PipelineLogEntry,
  type PipelineStage,
  type ResearchResult,
} from '../api/client'
import type { RecordWindow } from '../api/recordsWindow'
import { usePipelineSse } from '../hooks/usePipelineSse'
import { useLocale } from '../i18n/locale-context'
import type { MessageKey } from '../i18n/messages'
import { type ConnectorState, deriveConnectorState, failedStage } from '../workspace/connectorState'
import { formatAgo, formatCount, formatTime } from '../workspace/format'
import { PipelineProgress, PipelineSteps } from '../workspace/PipelineView'
import { recordColumns, toRecordRows } from '../workspace/recordFields'
import { RecordsTable } from '../workspace/RecordsTable'
import { logMessage, stageLabel } from '../workspace/stages'
import { useNow, useRecords } from '../workspace/useRecords'

type ConnectorDetailPageProps = {
  connectorId: string
  onConnectorChanged?: () => void
}

type Tab = 'overview' | 'data' | 'pipeline' | 'settings'

const TABS: { id: Tab; label: MessageKey }[] = [
  { id: 'overview', label: 'tabOverview' },
  { id: 'data', label: 'tabData' },
  { id: 'pipeline', label: 'tabPipeline' },
  { id: 'settings', label: 'tabSettings' },
]

const STATE_LABELS: Record<ConnectorState, MessageKey> = {
  draft: 'stateDraft',
  building: 'stateBuilding',
  needsInput: 'stateNeedsInput',
  needsApproval: 'stateNeedsApproval',
  failed: 'stateFailed',
  live: 'stateLive',
  quiet: 'stateQuiet',
}

const STATE_HINTS: Record<ConnectorState, MessageKey> = {
  draft: 'hintDraft',
  building: 'hintBuilding',
  needsInput: 'hintNeedsInput',
  needsApproval: 'hintNeedsApproval',
  failed: 'hintFailed',
  live: 'hintLive',
  quiet: 'hintQuiet',
}

function metricName(metric: Metric): string {
  return (metric.payload as { name?: string } | null)?.name ?? ''
}

function metricValue(metric: Metric): number {
  const value = (metric.payload as { value?: unknown } | null)?.value
  const parsed = typeof value === 'number' ? value : Number(value)
  return Number.isFinite(parsed) ? parsed : 0
}

function runSummary(metrics: Metric[]) {
  const latencies = metrics.filter((metric) => metricName(metric) === 'connector.latency_ms').map(metricValue)
  const sum = (name: string) =>
    metrics.filter((metric) => metricName(metric) === name).reduce((total, metric) => total + metricValue(metric), 0)
  return {
    requests: sum('connector.requests'),
    errors: sum('connector.errors'),
    latency: latencies.length === 0 ? null : latencies.reduce((a, b) => a + b, 0) / latencies.length,
    hasData: metrics.length > 0,
  }
}

export function ConnectorDetailPage({ connectorId, onConnectorChanged }: ConnectorDetailPageProps) {
  const { t, locale } = useLocale()
  const [tab, setTab] = useState<Tab>('overview')
  const [connector, setConnector] = useState<Connector | null>(null)
  const [versions, setVersions] = useState<ConnectorVersion[]>([])
  const [pipeline, setPipeline] = useState<PipelineExecution | null>(null)
  const [pipelineLoaded, setPipelineLoaded] = useState(false)
  const [metrics, setMetrics] = useState<Metric[]>([])
  const [logEntries, setLogEntries] = useState<PipelineLogEntry[]>([])
  const [logsError, setLogsError] = useState('')
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [sseError, setSseError] = useState('')
  const [secretRefs, setSecretRefs] = useState<string[]>([])
  const [chat, setChat] = useState<ConnectorChat | null>(null)
  const [chatAnswer, setChatAnswer] = useState('')
  const [isBusy, setIsBusy] = useState(false)
  const tabRefs = useRef<Record<Tab, HTMLButtonElement | null>>({
    overview: null,
    data: null,
    pipeline: null,
    settings: null,
  })

  const now = useNow()
  const hour = useRecords(connectorId, 'hour', t('loadConnectorFailed'))
  const hourRows = useMemo(() => toRecordRows(hour.records?.records ?? []), [hour.records])
  const lastRecordAt = hourRows[0]?.ts ?? null

  const loadPipeline = useCallback(async () => {
    try {
      const next = await apiClient.getPipeline(connectorId)
      setPipeline(next)
    } catch {
      setPipeline(null)
    } finally {
      setPipelineLoaded(true)
    }
  }, [connectorId])

  const loadDetail = useCallback(async () => {
    setError('')
    try {
      setConnector(await apiClient.getConnector(connectorId))
      setVersions(await apiClient.listVersions(connectorId))
      try {
        setChat(await apiClient.getConnectorChat(connectorId))
        setConnector(await apiClient.getConnector(connectorId))
        setVersions(await apiClient.listVersions(connectorId))
      } catch (chatError) {
        setChat(null)
        setError(chatError instanceof Error ? chatError.message : t('chatLoadFailed'))
      }
      try {
        const secrets: ConnectorSecrets = await apiClient.listSecrets(connectorId)
        setSecretRefs(secrets.refs ?? [])
      } catch {
        setSecretRefs([])
      }
      await loadPipeline()
      try {
        const persisted = await apiClient.pipelineLogs(connectorId)
        setLogEntries(persisted.logs ?? [])
        setLogsError('')
      } catch (loadError) {
        setLogEntries([])
        setLogsError(loadError instanceof Error ? loadError.message : t('logsFailed'))
      }
    } catch (detailError) {
      setError(detailError instanceof Error ? detailError.message : t('loadConnectorFailed'))
    }
  }, [connectorId, loadPipeline, t])

  useEffect(() => {
    void loadDetail()
  }, [loadDetail])

  useEffect(() => {
    if (!pipeline?.executionId) {
      return
    }
    let cancelled = false
    apiClient
      .metrics(pipeline.executionId)
      .then((next) => {
        if (!cancelled) {
          setMetrics(next)
        }
      })
      .catch(() => {
        if (!cancelled) {
          setMetrics([])
        }
      })
    return () => {
      cancelled = true
    }
  }, [pipeline?.executionId, pipeline?.status])

  const handleStageUpdated = useCallback(
    (stage: PipelineStage) => {
      setPipeline((current) =>
        current
          ? {
              ...current,
              currentStage: stage.name,
              stages: current.stages.map((item) => (item.name === stage.name ? stage : item)),
            }
          : current,
      )
      if (stage.status === 'SUCCESS' || stage.status === 'FAILED') {
        void apiClient
          .pipelineLogs(connectorId)
          .then((persisted) => setLogEntries(persisted.logs ?? []))
          .catch(() => undefined)
      }
      if (stage.name === 'RESEARCH' && stage.status === 'SUCCESS') {
        void loadDetail()
      }
    },
    [connectorId, loadDetail],
  )

  const handleExecutionStatus = useCallback(
    (event: { executionId: string; status: string }) => {
      setPipeline((current) => (current ? { ...current, status: event.status } : current))
      if (event.status === 'WAITING_INPUT' || event.status === 'WAITING_APPROVAL' || event.status === 'FAILED') {
        void loadDetail()
      }
    },
    [loadDetail],
  )

  const handleResearchNeedsInput = useCallback((payload: ResearchResult) => {
    setPipeline((current) =>
      current ? { ...current, status: 'WAITING_INPUT', currentStage: 'RESEARCH', research: payload } : current,
    )
    void loadDetail()
  }, [loadDetail])

  const ignoreLiveLog = useCallback(() => undefined, [])
  const handleSseError = useCallback(() => setSseError(t('sseLost')), [t])

  usePipelineSse({
    executionId: pipeline?.executionId,
    token: authTokenStorage.get(),
    onStageUpdated: handleStageUpdated,
    onExecutionFinished: handleExecutionStatus,
    onExecutionUpdated: handleExecutionStatus,
    onResearchNeedsInput: handleResearchNeedsInput,
    onLogAppend: ignoreLiveLog,
    onError: handleSseError,
  })

  async function runAction(action: () => Promise<unknown>, successNotice = '') {
    setIsBusy(true)
    setError('')
    setNotice('')
    try {
      await action()
      await loadDetail()
      if (successNotice) {
        setNotice(successNotice)
      }
    } catch (actionError) {
      setError(actionError instanceof Error && actionError.message ? actionError.message : t('actionFailed'))
    } finally {
      setIsBusy(false)
    }
  }

  const state = pipelineLoaded ? deriveConnectorState(pipeline, lastRecordAt, now) : null
  const stageName = stageLabel(t, state === 'failed' ? failedStage(pipeline) : pipeline?.currentStage)

  const startPipeline = () => runAction(() => apiClient.startPipeline(connectorId))
  const approveDeploy = () =>
    runAction(async () => {
      if (pipeline) {
        await apiClient.approve(connectorId, pipeline.executionId)
      }
    })
  const stopConnector = () => {
    if (globalThis.confirm(t('stopConfirm'))) {
      void runAction(() => apiClient.stop(connectorId))
    }
  }

  function selectTab(next: Tab) {
    setTab(next)
    tabRefs.current[next]?.focus()
  }

  function onTabKey(event: KeyboardEvent<HTMLButtonElement>) {
    const index = TABS.findIndex((item) => item.id === tab)
    const moves: Record<string, number> = {
      ArrowRight: (index + 1) % TABS.length,
      ArrowLeft: (index - 1 + TABS.length) % TABS.length,
      Home: 0,
      End: TABS.length - 1,
    }
    if (event.key in moves) {
      event.preventDefault()
      selectTab(TABS[moves[event.key]].id)
    }
  }

  let primary: { label: string; onClick: () => void } | null = null
  if ((state === 'draft' || state === 'failed') && !chat?.startBlocked) {
    primary = { label: t('startPipeline'), onClick: () => void startPipeline() }
  } else if (state === 'needsApproval') {
    primary = { label: t('approveDeploy'), onClick: () => void approveDeploy() }
  } else if (state === 'needsInput') {
    primary = {
      label: t('answerQuestions'),
      onClick: () => {
        setTab('overview')
        document.getElementById('chat-answer')?.focus()
      },
    }
  }

  return (
    <main className="page page-operate workspace">
      <header className="workspace-head">
        <div className="workspace-title">
          <div>
            <h1>{connector?.name ?? t('loadingConnector')}</h1>
            {connector ? (
              <p className="meta-line">
                v{connector.versionNumber} ·{' '}
                {connector.packageKind === 'RESEARCH_DRAFT' ? t('kindDraft') : t('kindManifest')}
              </p>
            ) : null}
          </div>
          <div className="workspace-actions">
            {state ? (
              <span className={`state-pill state-${state}`}>
                <span className="state-dot" aria-hidden="true" />
                {t(STATE_LABELS[state])}
              </span>
            ) : null}
            {primary ? (
              <button type="button" disabled={isBusy} onClick={primary.onClick}>
                {primary.label}
              </button>
            ) : null}
            <ActionsMenu
              disabled={isBusy}
              items={[
                { label: t('refresh'), onSelect: () => void loadDetail() },
                ...(state && state !== 'draft' && state !== 'failed' && state !== 'building'
                  ? [{ label: t('runAgain'), onSelect: () => void startPipeline() }]
                  : []),
                ...(state === 'live' || state === 'quiet'
                  ? [{ label: t('stopConnector'), onSelect: stopConnector, danger: true }]
                  : []),
              ]}
            />
          </div>
        </div>

        <div className="workspace-tabs" role="tablist" aria-label={t('workspaceSections')}>
          {TABS.map((item) => (
            <button
              key={item.id}
              ref={(node) => {
                tabRefs.current[item.id] = node
              }}
              id={`tab-${item.id}`}
              type="button"
              role="tab"
              className="workspace-tab"
              aria-selected={tab === item.id}
              aria-controls={`panel-${item.id}`}
              tabIndex={tab === item.id ? 0 : -1}
              onClick={() => setTab(item.id)}
              onKeyDown={onTabKey}
            >
              {t(item.label)}
            </button>
          ))}
        </div>
      </header>

      {error ? (
        <p className="error" role="alert">
          {error}
        </p>
      ) : null}
      {sseError ? <p className="warning">{sseError}</p> : null}
      {notice ? <p className="success">{notice}</p> : null}

      <section id={`panel-${tab}`} role="tabpanel" aria-labelledby={`tab-${tab}`} className="workspace-panel">
        {tab === 'overview' ? (
          <OverviewTab
            state={state}
            stageName={stageName}
            pipeline={pipeline}
            metrics={metrics}
            logEntries={logEntries}
            hourRows={hourRows}
            hourLoaded={hour.loaded}
            now={now}
            isBusy={isBusy}
            onApprove={() => void approveDeploy()}
            onOpenData={() => setTab('data')}
            onOpenPipeline={() => setTab('pipeline')}
            onOpenSettings={() => setTab('settings')}
            locale={locale}
            chat={chat}
            chatAnswer={chatAnswer}
            onChatAnswer={setChatAnswer}
            onChatChoice={(questionId, value) =>
              void runAction(async () => {
                await apiClient.answerConnectorChat(connectorId, questionId, value)
                setChatAnswer('')
                await loadDetail()
              })
            }
            onChatUndo={() =>
              void runAction(async () => {
                await apiClient.undoConnectorChatAnswer(connectorId)
                setChatAnswer('')
                await loadDetail()
              })
            }
          />
        ) : null}
        {tab === 'data' ? <DataTab connectorId={connectorId} /> : null}
        {tab === 'pipeline' ? (
          <PipelineTab pipeline={pipeline} logEntries={logEntries} logsError={logsError} />
        ) : null}
        {tab === 'settings' ? (
          <SettingsTab
            connectorId={connectorId}
            connector={connector}
            versions={versions}
            secretRefs={secretRefs}
            isBusy={isBusy}
            canStop={state === 'live' || state === 'quiet'}
            onSecrets={setSecretRefs}
            onRollback={(versionId) => void runAction(() => apiClient.rollback(connectorId, versionId))}
            onStop={stopConnector}
            onImported={(message) => void runAction(async () => undefined, message)}
            onManifestSaved={(message) => {
              onConnectorChanged?.()
              void runAction(async () => undefined, message)
            }}
            onError={setError}
          />
        ) : null}
      </section>
    </main>
  )
}

type MenuItem = { label: string; onSelect: () => void; danger?: boolean }

function ActionsMenu({ items, disabled }: { items: MenuItem[]; disabled: boolean }) {
  const { t } = useLocale()
  const [open, setOpen] = useState(false)
  const rootRef = useRef<HTMLDivElement>(null)
  const triggerRef = useRef<HTMLButtonElement>(null)

  useEffect(() => {
    if (!open) {
      return
    }
    rootRef.current?.querySelector<HTMLButtonElement>('[role="menuitem"]')?.focus()
    function onPointer(event: PointerEvent) {
      if (!rootRef.current?.contains(event.target as Node)) {
        setOpen(false)
      }
    }
    function onKey(event: globalThis.KeyboardEvent) {
      if (event.key === 'Escape') {
        setOpen(false)
        triggerRef.current?.focus()
      }
    }
    document.addEventListener('pointerdown', onPointer)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('pointerdown', onPointer)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])

  function onMenuKey(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') {
      return
    }
    event.preventDefault()
    const entries = [...(rootRef.current?.querySelectorAll<HTMLButtonElement>('[role="menuitem"]') ?? [])]
    const index = entries.indexOf(document.activeElement as HTMLButtonElement)
    const next = event.key === 'ArrowDown' ? (index + 1) % entries.length : (index - 1 + entries.length) % entries.length
    entries[next]?.focus()
  }

  return (
    <div className="menu" ref={rootRef}>
      <button
        ref={triggerRef}
        type="button"
        className="secondary menu-trigger"
        aria-haspopup="menu"
        aria-expanded={open}
        disabled={disabled}
        onClick={() => setOpen((current) => !current)}
      >
        {t('moreActions')}
      </button>
      {open ? (
        <div className="menu-list" role="menu" onKeyDown={onMenuKey}>
          {items.map((item) => (
            <button
              key={item.label}
              type="button"
              role="menuitem"
              className={item.danger ? 'menu-item is-danger' : 'menu-item'}
              onClick={() => {
                setOpen(false)
                triggerRef.current?.focus()
                item.onSelect()
              }}
            >
              {item.label}
            </button>
          ))}
        </div>
      ) : null}
    </div>
  )
}

type OverviewTabProps = {
  state: ConnectorState | null
  stageName: string
  pipeline: PipelineExecution | null
  metrics: Metric[]
  logEntries: PipelineLogEntry[]
  hourRows: ReturnType<typeof toRecordRows>
  hourLoaded: boolean
  now: number
  isBusy: boolean
  locale: 'en' | 'ru'
  onApprove: () => void
  onOpenData: () => void
  onOpenPipeline: () => void
  onOpenSettings: () => void
  chat: ConnectorChat | null
  chatAnswer: string
  onChatAnswer: (value: string) => void
  onChatChoice: (questionId: string, value: string) => void
  onChatUndo: () => void
}

function lastUserAnswerId(messages: ConnectorChat['messages']): string | null {
  for (let index = messages.length - 1; index >= 0; index -= 1) {
    if (messages[index]?.role === 'user') {
      return messages[index].id
    }
  }
  return null
}

function OverviewTab({
  state,
  stageName,
  pipeline,
  metrics,
  logEntries,
  hourRows,
  hourLoaded,
  now,
  isBusy,
  locale,
  chat,
  chatAnswer,
  onChatAnswer,
  onChatChoice,
  onChatUndo,
  onOpenSettings,
  onApprove,
  onOpenData,
  onOpenPipeline,
}: OverviewTabProps) {
  const { t } = useLocale()
  const run = runSummary(metrics)
  const stageError = pipeline?.stages.find((stage) => stage.status === 'FAILED')?.errorSummary
  const loggedError = [...logEntries].reverse().find((entry) => entry.level === 'ERROR')
  const lastError = stageError
    ? { message: stageError }
    : loggedError && !logMessage(t, loggedError.message).transition
      ? loggedError
      : null
  const latest = hourRows.slice(0, 5)
  const columns = recordColumns(hourRows)

  return (
    <div className="overview">
      <section className="work-block connector-chat" aria-labelledby="chat-title">
        <h2 id="chat-title">{t('chatTitle')}</h2>
        <p className="muted">{t('chatLead')}</p>
        {chat?.messages?.length ? (
          <ol className="chat-log">
            {chat.messages.map((message) => (
              <li key={message.id} className={message.role === 'user' ? 'chat-user' : 'chat-system'}>
                <span>{message.text}</span>
                {chat.canUndoAnswer && message.id === lastUserAnswerId(chat.messages) ? (
                  <button type="button" className="secondary chat-undo" disabled={isBusy} onClick={onChatUndo}>
                    {t('chatUndo')}
                  </button>
                ) : null}
              </li>
            ))}
          </ol>
        ) : (
          <p className="muted">{t('chatEmpty')}</p>
        )}
        {chat?.missingSecrets?.length ? (
          <p className="warning">
            {t('chatMissingSecret').replace('{secret}', chat.missingSecrets.join(', '))}{' '}
            <button type="button" className="secondary" onClick={onOpenSettings}>
              {t('chatOpenSecrets')}
            </button>
          </p>
        ) : null}
        {chat?.question ? (
          <form
            className="form"
            aria-labelledby="chat-question"
            onSubmit={(event) => {
              event.preventDefault()
              const data = new FormData(event.currentTarget)
              const custom = String(data.get('chatAnswer') ?? '').trim()
              const choice = String(data.get('chatChoice') ?? '').trim()
              const value = custom || choice
              if (!value || !chat.question) {
                return
              }
              onChatChoice(chat.question.id, value)
            }}
          >
            <fieldset className="chat-choices">
              <legend id="chat-question">{chat.question.prompt}</legend>
              {chat.question.choices.map((choice) => (
                <label key={choice}>
                  <input type="radio" name="chatChoice" value={choice} disabled={isBusy} />
                  {choice}
                </label>
              ))}
            </fieldset>
            <label htmlFor="chat-answer">{t('chatCustomAnswer')}</label>
            <input
              id="chat-answer"
              name="chatAnswer"
              value={chatAnswer}
              autoComplete="off"
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              enterKeyHint="send"
              onChange={(event) => onChatAnswer(event.target.value)}
            />
            <button type="submit" disabled={isBusy}>
              {t('chatSend')}
            </button>
          </form>
        ) : null}
      </section>

      {state ? (
        <div className={`next-step state-${state}`}>
          <p>{t(STATE_HINTS[state]).replace('{stage}', stageName)}</p>
          {state === 'needsApproval' ? (
            <button type="button" disabled={isBusy} onClick={onApprove}>
              {t('approveDeploy')}
            </button>
          ) : null}
          {state === 'failed' ? (
            <>
              {lastError ? (
                <p className="next-step-detail">
                  <strong>{t('lastError')}:</strong> {lastError.message}
                </p>
              ) : null}
              <button type="button" className="secondary" onClick={onOpenPipeline}>
                {t('openPipelineLog')}
              </button>
            </>
          ) : null}
        </div>
      ) : null}

      <section className="work-block" aria-labelledby="health-title" hidden={state === 'draft'}>
        <h2 id="health-title">{t('healthTitle')}</h2>
        <dl className="health-grid">
          <div className="metric-tile">
            <dt className="metric-label">{t('lastRecord')}</dt>
            <dd>
              {hourRows[0] ? (
                <time dateTime={new Date(hourRows[0].ts).toISOString()} title={formatTime(locale, hourRows[0].ts)}>
                  {formatAgo(locale, hourRows[0].ts, now)}
                </time>
              ) : (
                t('noneYet')
              )}
            </dd>
          </div>
          <div className="metric-tile">
            <dt className="metric-label">{t('recordsLastHour')}</dt>
            <dd>{formatCount(locale, hourRows.length)}</dd>
          </div>
          <div className="metric-tile">
            <dt className="metric-label">{t('lastRunErrors')}</dt>
            <dd className={run.errors > 0 ? 'is-bad' : undefined}>
              {run.hasData ? `${formatCount(locale, run.errors)} / ${formatCount(locale, run.requests)}` : '—'}
            </dd>
          </div>
          <div className="metric-tile">
            <dt className="metric-label">{t('lastRunLatency')}</dt>
            <dd>{run.latency == null ? '—' : `${Math.round(run.latency)} ms`}</dd>
          </div>
        </dl>
        <PipelineProgress pipeline={pipeline} />
      </section>

      <section className="work-block" aria-labelledby="latest-title" hidden={state === 'draft'}>
        <div className="block-head">
          <h2 id="latest-title">{t('latestRecords')}</h2>
          {hourRows.length > 0 ? (
            <button type="button" className="secondary" onClick={onOpenData}>
              {t('openData')}
            </button>
          ) : null}
        </div>
        {!hourLoaded ? <p className="muted">{t('loading')}</p> : null}
        {hourLoaded && latest.length === 0 ? <p className="muted">{t('noRecords')}</p> : null}
        {latest.length > 0 ? <RecordsTable rows={latest} columns={columns} /> : null}
      </section>
    </div>
  )
}

function DataTab({ connectorId }: { connectorId: string }) {
  const { t, locale } = useLocale()
  const [window, setWindow] = useState<RecordWindow>('hour')
  const { records, error, loaded } = useRecords(connectorId, window, t('loadConnectorFailed'))
  const rows = useMemo(() => toRecordRows(records?.records ?? []), [records])
  const columns = useMemo(() => recordColumns(rows), [rows])
  const windows: { id: RecordWindow; label: MessageKey }[] = [
    { id: 'minute', label: 'windowMinute' },
    { id: 'hour', label: 'windowHour' },
    { id: 'day', label: 'windowDay' },
  ]

  async function download() {
    const blob = await apiClient.downloadRecords(connectorId, window)
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `records-${window}.csv`
    link.click()
    URL.revokeObjectURL(url)
  }

  return (
    <div>
      <div className="block-head">
        <div>
          <h2>{t('collectedTitle')}</h2>
          <p className="muted">{t('collectedLead')}</p>
        </div>
      </div>
      <div className="data-toolbar">
        <div className="segmented-control" role="group" aria-label={t('collectedTitle')}>
          {windows.map((item) => (
            <button
              key={item.id}
              type="button"
              aria-pressed={window === item.id}
              onClick={() => setWindow(item.id)}
            >
              {t(item.label)}
            </button>
          ))}
        </div>
        <span className="meta-line">
          {formatCount(locale, rows.length)} {t('recordsShown')}
        </span>
        <button type="button" className="secondary" disabled={rows.length === 0} onClick={() => void download()}>
          {t('downloadCsv')}
        </button>
      </div>
      {error ? (
        <p className="error" role="alert">
          {error}
        </p>
      ) : null}
      {!loaded ? <p className="muted">{t('loading')}</p> : null}
      {loaded && !error && rows.length === 0 ? <p className="muted">{t('noRecords')}</p> : null}
      {rows.length > 0 ? <RecordsTable rows={rows} columns={columns} /> : null}
    </div>
  )
}

function PipelineTab({
  pipeline,
  logEntries,
  logsError,
}: {
  pipeline: PipelineExecution | null
  logEntries: PipelineLogEntry[]
  logsError: string
}) {
  const { t, locale } = useLocale()
  const entries = [...logEntries].sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt))

  return (
    <div className="pipeline-layout">
      <section aria-labelledby="stages-title">
        <h2 id="stages-title">{t('pipeline')}</h2>
        <PipelineSteps pipeline={pipeline} />
      </section>
      <section aria-labelledby="log-title">
        <h2 id="log-title">{t('logs')}</h2>
        <p className="muted">{t('logsLead')}</p>
        {logsError ? (
          <p className="error" role="alert">
            {logsError}
          </p>
        ) : null}
        {!logsError && entries.length === 0 ? <p className="muted">{t('noLogs')}</p> : null}
        <ol className="event-log">
          {entries.map((entry) => {
            const message = logMessage(t, entry.message)
            const hasPayload =
              !message.transition &&
              entry.payload != null &&
              typeof entry.payload === 'object' &&
              Object.keys(entry.payload as object).length > 0
            return (
              <li key={entry.id} className={`event level-${entry.level.toLowerCase()}`}>
                <div className="event-head">
                  <span className="event-stage">{stageLabel(t, entry.stage)}</span>
                  <time dateTime={entry.createdAt}>{formatTime(locale, Date.parse(entry.createdAt))}</time>
                </div>
                <p>{message.text}</p>
                {hasPayload ? (
                  <details>
                    <summary>{t('details')}</summary>
                    <pre>{JSON.stringify(entry.payload, null, 2)}</pre>
                  </details>
                ) : null}
              </li>
            )
          })}
        </ol>
      </section>
    </div>
  )
}

type SettingsTabProps = {
  connectorId: string
  connector: Connector | null
  versions: ConnectorVersion[]
  secretRefs: string[]
  isBusy: boolean
  canStop: boolean
  onSecrets: (refs: string[]) => void
  onRollback: (versionId: string) => void
  onStop: () => void
  onImported: (message: string) => void
  onManifestSaved: (message: string) => void
  onError: (message: string) => void
}

function SettingsTab({
  connectorId,
  connector,
  versions,
  secretRefs,
  isBusy,
  canStop,
  onSecrets,
  onRollback,
  onStop,
  onImported,
  onManifestSaved,
  onError,
}: SettingsTabProps) {
  const { t } = useLocale()
  const [secretRef, setSecretRef] = useState('')
  const [secretValue, setSecretValue] = useState('')
  const [savingSecret, setSavingSecret] = useState(false)
  const [githubBusy, setGithubBusy] = useState(false)
  const [githubNotice, setGithubNotice] = useState('')
  const [exportOwner, setExportOwner] = useState('')
  const [exportRepo, setExportRepo] = useState('')
  const [exportBranch, setExportBranch] = useState('main')
  const [exportPathPrefix, setExportPathPrefix] = useState('connectors')
  const [importOwner, setImportOwner] = useState('')
  const [importRepo, setImportRepo] = useState('')
  const [importPath, setImportPath] = useState('')
  const [importRef, setImportRef] = useState('main')
  const exportBlocked =
    connector?.packageKind === 'RESEARCH_DRAFT' || Boolean(connector?.contentDigest?.startsWith('sha256:pending'))
  const sortedVersions = [...versions].sort((a, b) => b.versionNumber - a.versionNumber)
  const draftManifest = connector?.packageKind === 'RESEARCH_DRAFT'
  const loadedYaml = draftManifest ? '' : (connector?.manifestYaml ?? '')
  const [manifestYaml, setManifestYaml] = useState(loadedYaml)
  const [manifestError, setManifestError] = useState('')
  const [savedVersion, setSavedVersion] = useState<number | null>(null)
  const [savingManifest, setSavingManifest] = useState(false)
  const manifestDirty = useRef(false)

  useEffect(() => {
    if (!manifestDirty.current) {
      setManifestYaml(loadedYaml)
    }
  }, [loadedYaml, connector?.versionNumber])

  async function saveSecret(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const ref = secretRef.trim()
    if (!ref || !secretValue) {
      onError(t('secretRequired'))
      return
    }
    setSavingSecret(true)
    try {
      const saved = await apiClient.putSecrets(connectorId, { [ref]: secretValue })
      onSecrets(saved.refs ?? [])
      setSecretRef('')
      setSecretValue('')
    } catch (saveError) {
      onError(saveError instanceof Error && saveError.message ? saveError.message : t('secretFailed'))
    } finally {
      setSavingSecret(false)
    }
  }

  async function exportGithub(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (exportBlocked) {
      onError(t('exportBlockedAction'))
      return
    }
    if (!exportOwner.trim() || !exportRepo.trim()) {
      onError(t('githubFields'))
      return
    }
    setGithubBusy(true)
    setGithubNotice('')
    try {
      const result = await apiClient.exportGithub(connectorId, {
        owner: exportOwner.trim(),
        repo: exportRepo.trim(),
        branch: exportBranch.trim() || 'main',
        pathPrefix: exportPathPrefix.trim() || 'connectors',
      })
      setGithubNotice(result.primaryUrl ? `${t('exported')}: ${result.primaryUrl}` : `${t('exported')} ${result.branch}`)
    } catch (exportError) {
      onError(exportError instanceof Error && exportError.message ? exportError.message : t('exportFailed'))
    } finally {
      setGithubBusy(false)
    }
  }

  async function importGithub(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!importOwner.trim() || !importRepo.trim() || !importPath.trim()) {
      onError(t('importFields'))
      return
    }
    setGithubBusy(true)
    setGithubNotice('')
    try {
      const imported = await apiClient.importGithub(connectorId, {
        owner: importOwner.trim(),
        repo: importRepo.trim(),
        path: importPath.trim(),
        ref: importRef.trim() || 'main',
      })
      onImported(`${t('imported')} v${imported.versionNumber}.`)
    } catch (importError) {
      onError(importError instanceof Error && importError.message ? importError.message : t('importFailed'))
    } finally {
      setGithubBusy(false)
    }
  }

  async function saveManifest(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSavingManifest(true)
    setManifestError('')
    setSavedVersion(null)
    try {
      const saved = await apiClient.saveManifest(connectorId, manifestYaml)
      manifestDirty.current = false
      setManifestYaml(saved.manifestYaml ?? manifestYaml)
      setSavedVersion(saved.versionNumber)
      onManifestSaved('')
    } catch (saveError) {
      setManifestError(
        saveError instanceof Error && saveError.message ? saveError.message : t('manifestSaveFailed'),
      )
    } finally {
      setSavingManifest(false)
    }
  }

  return (
    <div className="settings">
      <section className="settings-row" aria-labelledby="secrets-title">
        <div className="settings-intro">
          <h2 id="secrets-title">{t('secrets')}</h2>
          <p className="muted">{t('secretsLead')}</p>
        </div>
        <div className="settings-body">
          {secretRefs.length === 0 ? <p className="muted">{t('noSecrets')}</p> : null}
          {secretRefs.length > 0 ? (
            <ul className="kv-list">
              {secretRefs.map((ref) => (
                <li key={ref}>
                  <code>{ref}</code>
                  <span className="muted">{t('valueHidden')}</span>
                </li>
              ))}
            </ul>
          ) : null}
          <form className="form inline-form" onSubmit={(event) => void saveSecret(event)}>
            <label>
              {t('secretRef')}
              <input
                value={secretRef}
                onChange={(event) => setSecretRef(event.target.value)}
                placeholder="API_KEY"
                autoComplete="off"
                spellCheck={false}
              />
            </label>
            <label>
              {t('secretValue')}
              <input
                type="password"
                value={secretValue}
                onChange={(event) => setSecretValue(event.target.value)}
                placeholder={t('secretPlaceholder')}
                autoComplete="new-password"
              />
            </label>
            <button type="submit" disabled={savingSecret || !connector}>
              {savingSecret ? t('saving') : t('save')}
            </button>
          </form>
        </div>
      </section>

      <section className="settings-row" aria-labelledby="versions-title">
        <div className="settings-intro">
          <h2 id="versions-title">{t('versions')}</h2>
          <p className="muted">{t('versionsLead')}</p>
        </div>
        <div className="settings-body">
          {sortedVersions.length === 0 ? <p className="muted">{t('noVersions')}</p> : null}
          <ul className="version-list">
            {sortedVersions.map((version) => {
              const current = connector?.versionNumber === version.versionNumber
              const draft = version.packageKind === 'RESEARCH_DRAFT'
              return (
                <li key={version.id}>
                  <div>
                    <strong>
                      v{version.versionNumber}
                      {current ? <span className="tag">{t('current')}</span> : null}
                    </strong>
                    <span className="digest">{version.contentDigest ?? '—'}</span>
                  </div>
                  {!current && !draft ? (
                    <button
                      type="button"
                      className="secondary"
                      disabled={isBusy}
                      onClick={() => onRollback(version.id)}
                    >
                      {t('rollbackThis')}
                    </button>
                  ) : null}
                </li>
              )
            })}
          </ul>
        </div>
      </section>

      <section className="settings-row" aria-labelledby="manifest-title">
        <div className="settings-intro">
          <h2 id="manifest-title">{t('manifest')}</h2>
          <p className="muted">
            {connector?.packageKind === 'RESEARCH_DRAFT' ? t('draftManifest') : t('manifestLead')}
          </p>
        </div>
        <div className="settings-body">
          <form className="form manifest-editor" aria-labelledby="manifest-title" onSubmit={(event) => void saveManifest(event)}>
            <label htmlFor="manifest-yaml">{t('manifestYamlLabel')}</label>
            <textarea
              id="manifest-yaml"
              name="manifestYaml"
              className="manifest-yaml"
              rows={18}
              spellCheck={false}
              value={manifestYaml}
              aria-invalid={manifestError ? true : undefined}
              aria-describedby={manifestError ? 'manifest-yaml-error' : 'manifest-yaml-hint'}
              onChange={(event) => {
                manifestDirty.current = true
                setManifestYaml(event.target.value)
                setManifestError('')
                setSavedVersion(null)
              }}
            />
            <p className="field-hint" id="manifest-yaml-hint">
              {draftManifest ? t('draftManifest') : t('manifestLead')}
            </p>
            {manifestError ? (
              <p className="field-error" id="manifest-yaml-error" role="alert">
                {manifestError}
              </p>
            ) : null}
            {savedVersion != null ? (
              <p className="success">
                {t('manifestSaved')} v{savedVersion}
              </p>
            ) : null}
            <button type="submit" disabled={savingManifest || !connector || !manifestYaml.trim()}>
              {savingManifest ? t('saving') : t('saveManifest')}
            </button>
          </form>
        </div>
      </section>

      <section className="settings-row" aria-labelledby="github-title">
        <div className="settings-intro">
          <h2 id="github-title">{t('github')}</h2>
          <p className="muted">{t('githubLead')}</p>
        </div>
        <div className="settings-body">
          {exportBlocked ? <p className="muted">{t('exportBlocked')}</p> : null}
          {githubNotice ? <p className="success">{githubNotice}</p> : null}
          <details>
            <summary>{t('export')}</summary>
            <form className="form" onSubmit={(event) => void exportGithub(event)}>
              <div className="field-pair">
                <label>
                  {t('owner')}
                  <input value={exportOwner} onChange={(event) => setExportOwner(event.target.value)} placeholder="acme" autoComplete="off" />
                </label>
                <label>
                  {t('repo')}
                  <input value={exportRepo} onChange={(event) => setExportRepo(event.target.value)} placeholder="connectors" autoComplete="off" />
                </label>
                <label>
                  {t('branch')}
                  <input value={exportBranch} onChange={(event) => setExportBranch(event.target.value)} autoComplete="off" />
                </label>
                <label>
                  {t('pathPrefix')}
                  <input value={exportPathPrefix} onChange={(event) => setExportPathPrefix(event.target.value)} autoComplete="off" />
                </label>
              </div>
              <button type="submit" disabled={githubBusy || !connector || exportBlocked}>
                {githubBusy ? t('working') : t('exportGithub')}
              </button>
            </form>
          </details>
          <details>
            <summary>{t('import')}</summary>
            <form className="form" onSubmit={(event) => void importGithub(event)}>
              <div className="field-pair">
                <label>
                  {t('owner')}
                  <input value={importOwner} onChange={(event) => setImportOwner(event.target.value)} placeholder="acme" autoComplete="off" />
                </label>
                <label>
                  {t('repo')}
                  <input value={importRepo} onChange={(event) => setImportRepo(event.target.value)} placeholder="connectors" autoComplete="off" />
                </label>
                <label>
                  {t('path')}
                  <input
                    value={importPath}
                    onChange={(event) => setImportPath(event.target.value)}
                    placeholder="connectors/echo-rest/manifest.yaml"
                    autoComplete="off"
                  />
                </label>
                <label>
                  {t('gitRef')}
                  <input value={importRef} onChange={(event) => setImportRef(event.target.value)} autoComplete="off" />
                </label>
              </div>
              <button type="submit" disabled={githubBusy || !connector}>
                {githubBusy ? t('working') : t('importGithub')}
              </button>
            </form>
          </details>
        </div>
      </section>

      <section className="settings-row" aria-labelledby="danger-title">
        <div className="settings-intro">
          <h2 id="danger-title">{t('dangerTitle')}</h2>
          <p className="muted">{t('dangerLead')}</p>
        </div>
        <div className="settings-body">
          <p className="meta-line">
            {t('connectorIdLabel')}: <code>{connectorId}</code>
          </p>
          <button type="button" className="danger" disabled={isBusy || !canStop} onClick={onStop}>
            {t('stopConnector')}
          </button>
        </div>
      </section>
    </div>
  )
}
