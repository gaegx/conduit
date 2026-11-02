// Dev: hit published platform/analytics ports. Compose/nginx build sets empty → same-origin /api.
export const API_BASE_URL =
  import.meta.env.VITE_PLATFORM_API_URL ??
  (import.meta.env.DEV ? 'http://localhost:8080' : '')
export const ANALYTICS_BASE_URL =
  import.meta.env.VITE_ANALYTICS_API_URL ??
  (import.meta.env.DEV ? 'http://localhost:8082' : '')

const TOKEN_KEY = 'diploma.jwt'

export type Connector = {
  id: string
  name: string
  versionNumber: number
  status: string
  manifest: unknown
  contentDigest?: string
  artifactUri?: string
  packageKind?: string
}

export type PipelineStage = {
  name: string
  status: string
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
  userIntent: string
  paramsHints?: Record<string, string>
  credentialsHints?: Record<string, string>
  transportHint?: string
  pollingIntervalHint?: string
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
    const message = await response.text()
    throw new Error(message || `Request failed with ${response.status}`)
  }

  if (response.status === 204) {
    return undefined as T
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

  startPipeline(connectorId: string): Promise<{ executionId: string }> {
    return request(`/api/connectors/${connectorId}/pipeline/start`, {
      method: 'POST',
      body: JSON.stringify({}),
    })
  },

  getPipeline(connectorId: string): Promise<PipelineExecution> {
    return request(`/api/connectors/${connectorId}/pipeline`)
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

  async metrics(executionId: string): Promise<Metric[]> {
    const url = new URL('/api/metrics', ANALYTICS_BASE_URL)
    url.searchParams.set('executionId', executionId)
    const token = authTokenStorage.get()
    const response = await fetch(url, {
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
    })
    if (!response.ok) {
      return []
    }
    return response.json() as Promise<Metric[]>
  },
}
