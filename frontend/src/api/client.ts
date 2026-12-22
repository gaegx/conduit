import { recordsPath, type RecordWindow } from './recordsWindow'
import { resolveServiceUrl } from './serviceUrl'

// Dev: hit published platform/analytics ports. Compose/nginx build sets empty → same-origin /api.
export const API_BASE_URL =
  import.meta.env.VITE_PLATFORM_API_URL ??
  (import.meta.env.DEV ? 'http://localhost:8080' : '')
export const ANALYTICS_BASE_URL =
  import.meta.env.VITE_ANALYTICS_API_URL ??
  (import.meta.env.DEV ? 'http://localhost:8082' : '')

const TOKEN_KEY = 'diploma.jwt'
export const UNAUTHORIZED_EVENT = 'diploma:unauthorized'

export type Connector = {
  id: string
  name: string
  versionNumber: number
  status: string
  manifest: unknown
  manifestYaml?: string | null
  contentDigest?: string
  artifactUri?: string
  packageKind?: string
}

export type PipelineStage = {
  name: string
  status: string
  errorSummary?: string | null
}

export type ConnectorChatMessage = {
  id: string
  role: 'system' | 'user' | string
  text: string
  questionId?: string | null
  paramName?: string | null
  choices?: string[] | null
  open?: boolean
  createdAt?: string
}

export type ConnectorChat = {
  messages: ConnectorChatMessage[]
  question?: {
    id: string
    paramName: string
    prompt: string
    choices: string[]
  } | null
  missingSecrets: string[]
  startBlocked: boolean
  canUndoAnswer?: boolean
}

export type ResearchQuestion = {
  id: string
  gap: string
  kind: 'choice' | 'text' | 'confirm' | string
  prompt: string
  options?: string[] | null
  suggestedAnswers?: string[] | null
  required: boolean
  target: { field: string }
}

export type ResearchResult = {
  status?: string
  questions?: ResearchQuestion[] | null
  warnings?: string[]
  confidence?: number
  selectedOperationIds?: string[]
  error?: { code?: string; message?: string } | null
  manifestYaml?: string | null
}

export type PipelineExecution = {
  executionId: string
  connectorId: string
  versionId: string
  status: string
  currentStage: string
  stages: PipelineStage[]
  research?: ResearchResult | null
}

export type Metric = {
  eventId: string
  type: string
  connectorId: string
  executionId: string
  stage: string
  ts: string
  payload: unknown
}

export type ResearchInput = {
  openapiInline?: string
  openapiUrl?: string
  docsText?: string
  sourceUrl?: string
  userIntent: string
  paramsHints?: Record<string, string>
  credentialsHints?: Record<string, string>
  transportHint?: string
  pollingIntervalHint?: string
}

export type CollectedRecord = {
  ts: string
  connectorId: string
  executionId: string
  stage: string
  eventType: string
  topic: string
  payload: string
}

export type RecordsResponse = {
  window: string
  archiveUri: string
  records: CollectedRecord[]
}

export type ConnectorVersion = {
  id: string
  versionNumber: number
  contentDigest?: string
  artifactUri?: string
  packageKind?: string
  status?: string
  researchStatus?: string
}

export type GithubExportRequest = {
  owner: string
  repo: string
  branch?: string
  pathPrefix?: string
}

export type GithubExportResponse = {
  owner: string
  repo: string
  branch: string
  paths: string[]
  primaryUrl: string
  contentDigest: string
}

export type GithubImportRequest = {
  owner: string
  repo: string
  path: string
  ref?: string
}

export type ConnectorSecrets = {
  refs: string[]
}

export type PipelineLogEntry = {
  id: number
  stage: string
  level: string
  message: string
  createdAt: string
  payload: unknown
}

export type PipelineLogsResponse = {
  executionId: string | null
  logs: PipelineLogEntry[]
}

export const authTokenStorage = {
  get(): string | null {
    return globalThis.localStorage?.getItem(TOKEN_KEY) ?? null
  },
  set(token: string): void {
    globalThis.localStorage?.setItem(TOKEN_KEY, token)
  },
  clear(): void {
    globalThis.localStorage?.removeItem(TOKEN_KEY)
  },
}

export function tokenExpired(token: string, now = Date.now()): boolean {
  const parts = token.split('.')
  if (parts.length < 2) {
    return true
  }
  try {
    const normalized = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4)
    const payload = JSON.parse(globalThis.atob(padded)) as { exp?: unknown }
    return typeof payload.exp !== 'number' || payload.exp * 1000 <= now
  } catch {
    return true
  }
}

function rejectSession(): void {
  authTokenStorage.clear()
  globalThis.dispatchEvent?.(new Event(UNAUTHORIZED_EVENT))
}

export class ApiRequestError extends Error {
  readonly status: number
  readonly code: string | undefined

  constructor(message: string, status: number, code?: string) {
    super(message)
    this.name = 'ApiRequestError'
    this.status = status
    this.code = code
  }
}

function apiErrorMessage(body: string, status: number): string {
  if (!body) {
    return `Request failed with ${status}`
  }
  try {
    const parsed = JSON.parse(body) as { message?: unknown }
    if (typeof parsed.message === 'string' && parsed.message.trim() && parsed.message !== 'No message available') {
      return parsed.message
    }
  } catch {
    return body
  }
  return body
}

function apiErrorCode(body: string): string | undefined {
  if (!body) {
    return undefined
  }
  try {
    const parsed = JSON.parse(body) as { code?: unknown }
    if (typeof parsed.code === 'string' && parsed.code.trim()) {
      return parsed.code
    }
  } catch {
    return undefined
  }
  return undefined
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const token = authTokenStorage.get()
  const headers = {
    ...(init.body ? { 'Content-Type': 'application/json' } : {}),
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
    ...init.headers,
  }

  const response = await fetch(`${API_BASE_URL}${path}`, {
    ...init,
    headers,
  })

  if (!response.ok) {
    if (response.status === 401 && !path.startsWith('/api/auth/')) {
      rejectSession()
    }
    const message = await response.text()
    throw new ApiRequestError(apiErrorMessage(message, response.status), response.status, apiErrorCode(message))
  }

  if (response.status === 204) {
    return undefined as T
  }

  if (typeof response.text === 'function') {
    const text = await response.text()
    if (!text) {
      return undefined as T
    }
    return JSON.parse(text) as T
  }

  return response.json() as Promise<T>
}

export const apiClient = {
  async login(username: string, password: string): Promise<string> {
    const response = await request<{ accessToken: string }>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    })
    authTokenStorage.set(response.accessToken)
    return response.accessToken
  },

  register(
    username: string,
    email: string,
    password: string,
    locale: 'ru' | 'en',
  ): Promise<{ mailSent: boolean }> {
    return request('/api/auth/register', {
      method: 'POST',
      body: JSON.stringify({ username, email, password, locale }),
    })
  },

  verify(token: string): Promise<void> {
    return request('/api/auth/verify', {
      method: 'POST',
      body: JSON.stringify({ token }),
    })
  },

  bindEmail(
    username: string,
    password: string,
    email: string,
    locale: 'ru' | 'en',
  ): Promise<{ mailSent: boolean }> {
    return request('/api/auth/bind-email', {
      method: 'POST',
      body: JSON.stringify({ username, password, email, locale }),
    })
  },

  resendVerification(email: string): Promise<void> {
    return request('/api/auth/resend-verification', {
      method: 'POST',
      body: JSON.stringify({ email }),
    })
  },

  forgotPassword(email: string, locale: 'ru' | 'en'): Promise<void> {
    return request('/api/auth/forgot-password', {
      method: 'POST',
      body: JSON.stringify({ email, locale }),
    })
  },

  resetPassword(token: string, password: string): Promise<void> {
    return request('/api/auth/reset-password', {
      method: 'POST',
      body: JSON.stringify({ token, password }),
    })
  },

  listRecords(connectorId: string, window: RecordWindow): Promise<RecordsResponse> {
    return request(recordsPath(connectorId, window))
  },

  async downloadRecords(connectorId: string, window: RecordWindow): Promise<Blob> {
    const token = authTokenStorage.get()
    const response = await fetch(`${API_BASE_URL}/api/connectors/${connectorId}/records.csv?window=${window}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    })
    if (!response.ok) {
      if (response.status === 401) {
        rejectSession()
      }
      throw new Error(await response.text())
    }
    return response.blob()
  },

  listConnectors(): Promise<Connector[]> {
    return request('/api/connectors')
  },

  createConnector(name: string, manifest: unknown): Promise<Connector> {
    return request('/api/connectors', {
      method: 'POST',
      body: JSON.stringify({ name, manifest }),
    })
  },

  createConnectorFromYaml(name: string, manifestYaml: string): Promise<Connector> {
    return request('/api/connectors', {
      method: 'POST',
      body: JSON.stringify({ name, manifestYaml }),
    })
  },

  createConnectorFromResearch(name: string, researchInput: ResearchInput): Promise<Connector> {
    return request('/api/connectors', {
      method: 'POST',
      body: JSON.stringify({ name, researchInput }),
    })
  },

  getConnector(id: string): Promise<Connector> {
    return request(`/api/connectors/${id}`)
  },

  saveManifest(connectorId: string, manifestYaml: string): Promise<Connector> {
    return request(`/api/connectors/${connectorId}/manifest`, {
      method: 'POST',
      body: JSON.stringify({ manifestYaml }),
    })
  },

  listVersions(id: string): Promise<ConnectorVersion[]> {
    return request(`/api/connectors/${id}/versions`)
  },

  exportGithub(connectorId: string, body: GithubExportRequest): Promise<GithubExportResponse> {
    return request(`/api/connectors/${connectorId}/export/github`, {
      method: 'POST',
      body: JSON.stringify(body),
    })
  },

  importGithub(connectorId: string, body: GithubImportRequest): Promise<Connector> {
    return request(`/api/connectors/${connectorId}/import/github`, {
      method: 'POST',
      body: JSON.stringify(body),
    })
  },

  stop(connectorId: string): Promise<void> {
    return request(`/api/connectors/${connectorId}/stop`, {
      method: 'POST',
      body: JSON.stringify({}),
    })
  },

  getConnectorChat(connectorId: string): Promise<ConnectorChat> {
    return request(`/api/connectors/${connectorId}/chat`)
  },

  answerConnectorChat(connectorId: string, questionId: string, value: string): Promise<ConnectorChat> {
    return request(`/api/connectors/${connectorId}/chat/answers`, {
      method: 'POST',
      body: JSON.stringify({ questionId, value }),
    })
  },

  undoConnectorChatAnswer(connectorId: string): Promise<ConnectorChat> {
    return request(`/api/connectors/${connectorId}/chat/answers/undo`, {
      method: 'POST',
      body: JSON.stringify({}),
    })
  },

  startPipeline(connectorId: string): Promise<{ executionId: string }> {
    return request(`/api/connectors/${connectorId}/pipeline/start`, {
      method: 'POST',
      body: JSON.stringify({}),
    })
  },

  getPipeline(connectorId: string): Promise<PipelineExecution> {
    return request(`/api/connectors/${connectorId}/pipeline`)
  },

  pipelineLogs(connectorId: string): Promise<PipelineLogsResponse> {
    return request(`/api/connectors/${connectorId}/pipeline/logs`)
  },

  submitResearchAnswers(
    connectorId: string,
    answers: Record<string, string>,
  ): Promise<{ executionId: string; round: number }> {
    return request(`/api/connectors/${connectorId}/pipeline/research/answers`, {
      method: 'POST',
      body: JSON.stringify({ answers }),
    })
  },

  approve(connectorId: string, executionId: string): Promise<void> {
    return request(`/api/connectors/${connectorId}/approve`, {
      method: 'POST',
      body: JSON.stringify({ executionId }),
    })
  },

  rollback(connectorId: string, versionId: string): Promise<void> {
    return request(`/api/connectors/${connectorId}/rollback`, {
      method: 'POST',
      body: JSON.stringify({ versionId }),
    })
  },

  listSecrets(connectorId: string): Promise<ConnectorSecrets> {
    return request(`/api/connectors/${connectorId}/secrets`)
  },

  putSecrets(connectorId: string, secrets: Record<string, string>): Promise<ConnectorSecrets> {
    return request(`/api/connectors/${connectorId}/secrets`, {
      method: 'PUT',
      body: JSON.stringify({ secrets }),
    })
  },

  async metrics(executionId: string): Promise<Metric[]> {
    const url = resolveServiceUrl('/api/metrics', ANALYTICS_BASE_URL)
    url.searchParams.set('executionId', executionId)
    const token = authTokenStorage.get()
    const response = await fetch(url, {
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
    })
    if (response.status === 401) {
      rejectSession()
      return []
    }
    if (!response.ok) {
      return []
    }
    return response.json() as Promise<Metric[]>
  },
}
