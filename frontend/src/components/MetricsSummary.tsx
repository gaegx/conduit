import type { Metric } from '../api/client'

type MetricsSummaryProps = {
  metrics: Metric[]
  executionId?: string
  connectorId?: string
}

const GRAFANA_BASE = import.meta.env.VITE_GRAFANA_URL ?? 'http://localhost:3000'

function num(value: unknown): number | null {
  if (typeof value === 'number' && Number.isFinite(value)) {
    return value
  }
  if (typeof value === 'string' && value.trim() !== '' && Number.isFinite(Number(value))) {
    return Number(value)
  }
  return null
}

function payloadName(metric: Metric): string {
  const payload = metric.payload as { name?: string } | null
  return payload?.name ?? ''
}

function payloadValue(metric: Metric): number | null {
  const payload = metric.payload as { value?: unknown } | null
  return num(payload?.value)
}

function payloadTags(metric: Metric): Record<string, string> {
  const payload = metric.payload as { tags?: Record<string, unknown> } | null
  const tags = payload?.tags
  if (!tags || typeof tags !== 'object') {
    return {}
  }
  const out: Record<string, string> = {}
  for (const [key, value] of Object.entries(tags)) {
    if (value != null) {
      out[key] = String(value)
    }
  }
  return out
}

function percentile(sorted: number[], p: number): number | null {
  if (sorted.length === 0) {
    return null
  }
  const idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil((p / 100) * sorted.length) - 1))
  return sorted[idx]
}

function grafanaUrl(path: string, params: Record<string, string | undefined>): string {
  const url = new URL(path, GRAFANA_BASE)
  for (const [key, value] of Object.entries(params)) {
    if (value) {
      url.searchParams.set(`var-${key}`, value)
    }
  }
  url.searchParams.set('from', 'now-6h')
  url.searchParams.set('to', 'now')
  return url.toString()
}

export function MetricsSummary({ metrics, executionId, connectorId }: MetricsSummaryProps) {
  const latencies = metrics
    .filter((m) => payloadName(m) === 'connector.latency_ms')
    .map(payloadValue)
    .filter((v): v is number => v != null)
    .sort((a, b) => a - b)

  const requests = metrics
    .filter((m) => payloadName(m) === 'connector.requests')
    .reduce((sum, m) => sum + (payloadValue(m) ?? 0), 0)

  const errors = metrics
    .filter((m) => payloadName(m) === 'connector.errors')
    .reduce((sum, m) => sum + (payloadValue(m) ?? 0), 0)

  const tokenMetrics = metrics.filter((m) => payloadName(m) === 'llm.tokens')
  const totalTokens = tokenMetrics.reduce((sum, m) => sum + (payloadValue(m) ?? 0), 0)
  const promptTokens = tokenMetrics.reduce(
    (sum, m) => sum + (num(payloadTags(m).prompt_tokens) ?? 0),
    0,
  )
  const completionTokens = tokenMetrics.reduce(
    (sum, m) => sum + (num(payloadTags(m).completion_tokens) ?? 0),
    0,
  )

  const avgLatency =
    latencies.length === 0 ? null : latencies.reduce((a, b) => a + b, 0) / latencies.length
  const p95 = percentile(latencies, 95)

  const perfUrl = grafanaUrl('/d/diploma-connector-perf/connector-performance', {
    execution: executionId,
    connector: connectorId,
  })
  const tokensUrl = grafanaUrl('/d/diploma-llm-tokens/llm-token-consumption', {
    execution: executionId,
  })
  const logsUrl = grafanaUrl('/d/diploma-logs/platform-logs', {})

  return (
    <section className="metrics-summary">
      <div className="metrics-grid">
        <div className="metric-tile">
          <span className="metric-label">Requests</span>
          <strong>{requests}</strong>
        </div>
        <div className="metric-tile">
          <span className="metric-label">Errors</span>
          <strong>{errors}</strong>
        </div>
        <div className="metric-tile">
          <span className="metric-label">Avg latency</span>
          <strong>{avgLatency == null ? '—' : `${avgLatency.toFixed(1)} ms`}</strong>
        </div>
        <div className="metric-tile">
          <span className="metric-label">p95 latency</span>
          <strong>{p95 == null ? '—' : `${p95.toFixed(1)} ms`}</strong>
        </div>
        <div className="metric-tile">
          <span className="metric-label">LLM tokens</span>
          <strong>{totalTokens}</strong>
          <span className="metric-sub">
            prompt {promptTokens} · completion {completionTokens}
          </span>
        </div>
        <div className="metric-tile">
          <span className="metric-label">LLM calls</span>
          <strong>{tokenMetrics.length}</strong>
        </div>
      </div>

      <div className="actions">
        <a className="button-link" href={perfUrl} target="_blank" rel="noreferrer">
          Grafana · performance
        </a>
        <a className="button-link" href={tokensUrl} target="_blank" rel="noreferrer">
          Grafana · LLM tokens
        </a>
        <a className="button-link" href={logsUrl} target="_blank" rel="noreferrer">
          Grafana · Loki logs
        </a>
      </div>

      {metrics.length === 0 ? (
        <p className="muted">No telemetry for this execution yet. Run sandbox / research with LLM to fill charts.</p>
      ) : null}
    </section>
  )
}
