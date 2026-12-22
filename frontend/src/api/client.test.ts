import { beforeEach, describe, expect, it, vi } from 'vitest'

import { ApiRequestError, apiClient, authTokenStorage } from './client'

function createLocalStorage() {
  const values = new Map<string, string>()
  return {
    clear: () => values.clear(),
    getItem: (key: string) => values.get(key) ?? null,
    removeItem: (key: string) => values.delete(key),
    setItem: (key: string, value: string) => values.set(key, value),
  }
}

describe('apiClient', () => {
  beforeEach(() => {
    vi.stubGlobal('localStorage', createLocalStorage())
    localStorage.clear()
    vi.restoreAllMocks()
  })

  it('persists the login access token in localStorage', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({ accessToken: 'jwt-token' }),
      }),
    )

    await apiClient.login('admin', 'secret')

    expect(authTokenStorage.get()).toBe('jwt-token')
  })

  it('clears an expired session when the API returns 401', async () => {
    authTokenStorage.set('jwt-token')
    const unauthorized = vi.fn()
    vi.stubGlobal('dispatchEvent', unauthorized)
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 401,
        text: async () => '',
      }),
    )

    await expect(apiClient.listConnectors()).rejects.toThrow('Request failed with 401')
    expect(authTokenStorage.get()).toBeNull()
    expect(unauthorized).toHaveBeenCalled()
  })

  it('sends the JWT as a bearer token for authenticated requests', async () => {
    authTokenStorage.set('jwt-token')
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => [],
    })
    vi.stubGlobal('fetch', fetchMock)

    await apiClient.listConnectors()

    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/connectors',
      expect.objectContaining({
        headers: expect.objectContaining({
          Authorization: 'Bearer jwt-token',
        }),
      }),
    )
  })

  it('sends the JWT as a bearer token for analytics metrics requests', async () => {
    authTokenStorage.set('jwt-token')
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => [],
    })
    vi.stubGlobal('fetch', fetchMock)

    await apiClient.metrics('execution-1')

    expect(fetchMock).toHaveBeenCalledWith(
      expect.objectContaining({
        href: 'http://localhost:8082/api/metrics?executionId=execution-1',
      }),
      expect.objectContaining({
        headers: expect.objectContaining({
          Authorization: 'Bearer jwt-token',
        }),
      }),
    )
  })

  it('lists connector versions and stops a running connector', async () => {
    authTokenStorage.set('jwt-token')
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: true,
        json: async () => [{ id: 'v1', versionNumber: 1, packageKind: 'MANIFEST' }],
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 204,
        json: async () => undefined,
      })
    vi.stubGlobal('fetch', fetchMock)

    await apiClient.listVersions('connector-1')
    await apiClient.stop('connector-1')

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      'http://localhost:8080/api/connectors/connector-1/versions',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer jwt-token' }),
      }),
    )
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      'http://localhost:8080/api/connectors/connector-1/stop',
      expect.objectContaining({
        method: 'POST',
        headers: expect.objectContaining({ Authorization: 'Bearer jwt-token' }),
      }),
    )
  })

  it('posts GitHub export and import with the JWT header', async () => {
    authTokenStorage.set('jwt-token')
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          owner: 'acme',
          repo: 'connectors',
          branch: 'main',
          paths: ['connectors/echo-rest/manifest.yaml'],
          primaryUrl: 'https://github.com/acme/connectors/blob/main/connectors/echo-rest/manifest.yaml',
          contentDigest: 'sha256:abc',
        }),
      })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({
          id: 'connector-1',
          name: 'Echo REST',
          versionNumber: 2,
          status: 'DRAFT',
          manifest: {},
          packageKind: 'MANIFEST',
        }),
      })
    vi.stubGlobal('fetch', fetchMock)

    await apiClient.exportGithub('connector-1', {
      owner: 'acme',
      repo: 'connectors',
      branch: 'main',
      pathPrefix: 'connectors',
    })
    await apiClient.importGithub('connector-1', {
      owner: 'acme',
      repo: 'connectors',
      path: 'connectors/echo-rest/manifest.yaml',
      ref: 'main',
    })

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      'http://localhost:8080/api/connectors/connector-1/export/github',
      expect.objectContaining({
        method: 'POST',
        headers: expect.objectContaining({ Authorization: 'Bearer jwt-token' }),
      }),
    )
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      'http://localhost:8080/api/connectors/connector-1/import/github',
      expect.objectContaining({
        method: 'POST',
        headers: expect.objectContaining({ Authorization: 'Bearer jwt-token' }),
      }),
    )
  })

  it('saves an edited manifest without starting the pipeline', async () => {
    authTokenStorage.set('jwt-token')
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        id: 'connector-1',
        name: 'Echo',
        versionNumber: 2,
        status: 'CREATED',
        manifest: {},
        manifestYaml: 'apiVersion: connector.diploma/v1\n',
        packageKind: 'MANIFEST',
      }),
    })
    vi.stubGlobal('fetch', fetchMock)

    const saved = await apiClient.saveManifest('connector-1', 'apiVersion: connector.diploma/v1\n')

    expect(saved.versionNumber).toBe(2)
    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/connectors/connector-1/manifest',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ manifestYaml: 'apiVersion: connector.diploma/v1\n' }),
      }),
    )
  })

  it('surfaces a manifest validation error from the API', async () => {
    authTokenStorage.set('jwt-token')
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 400,
        text: async () => 'metadata.id must stay echo-rest',
      }),
    )

    await expect(apiClient.saveManifest('connector-1', 'id: other')).rejects.toThrow(
      'metadata.id must stay echo-rest',
    )
  })

  it('reads the API error message from a JSON error body', async () => {
    authTokenStorage.set('jwt-token')
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 400,
        text: async () =>
          JSON.stringify({
            status: 400,
            error: 'Bad Request',
            message: 'metadata.id must stay echo-rest',
          }),
      }),
    )

    await expect(apiClient.saveManifest('connector-1', 'id: other')).rejects.toThrow(
      'metadata.id must stay echo-rest',
    )
  })

  it('sends research sourceUrl when creating a connector from documentation', async () => {
    authTokenStorage.set('jwt-token')
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        id: 'connector-1',
        name: 'Docs API',
        versionNumber: 1,
        status: 'DRAFT',
        manifest: {},
        packageKind: 'RESEARCH_DRAFT',
      }),
    })
    vi.stubGlobal('fetch', fetchMock)

    await apiClient.createConnectorFromResearch('Docs API', {
      sourceUrl: 'https://docs.example.com/api',
      userIntent: 'Poll weather',
    })

    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/connectors',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          name: 'Docs API',
          researchInput: {
            sourceUrl: 'https://docs.example.com/api',
            userIntent: 'Poll weather',
          },
        }),
        headers: expect.objectContaining({ Authorization: 'Bearer jwt-token' }),
      }),
    )
  })

  it('loads persisted pipeline logs for a connector', async () => {
    authTokenStorage.set('jwt-token')
    const logs = {
      executionId: 'exec-1',
      logs: [
        {
          id: 1,
          stage: 'SANDBOX',
          level: 'INFO',
          message: 'Sandbox started',
          createdAt: '2026-12-20T12:00:00Z',
          payload: {},
        },
      ],
    }
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => logs,
    })
    vi.stubGlobal('fetch', fetchMock)

    await expect(apiClient.pipelineLogs('connector-1')).resolves.toEqual(logs)

    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/connectors/connector-1/pipeline/logs',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer jwt-token' }),
      }),
    )
  })

  it('loads connector secret refs and upserts secret values', async () => {
    authTokenStorage.set('jwt-token')
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({ refs: ['OPENWEATHER_API_KEY'] }),
      })
      .mockResolvedValueOnce({
        ok: true,
        json: async () => ({ refs: ['OPENWEATHER_API_KEY'] }),
      })
    vi.stubGlobal('fetch', fetchMock)

    await expect(apiClient.listSecrets('connector-1')).resolves.toEqual({
      refs: ['OPENWEATHER_API_KEY'],
    })
    await apiClient.putSecrets('connector-1', { OPENWEATHER_API_KEY: 'ow-live-secret-value' })

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      'http://localhost:8080/api/connectors/connector-1/secrets',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer jwt-token' }),
      }),
    )
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      'http://localhost:8080/api/connectors/connector-1/secrets',
      expect.objectContaining({
        method: 'PUT',
        body: JSON.stringify({ secrets: { OPENWEATHER_API_KEY: 'ow-live-secret-value' } }),
        headers: expect.objectContaining({ Authorization: 'Bearer jwt-token' }),
      }),
    )
  })

  it('registers with email and does not store a token', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      status: 201,
      text: async () => JSON.stringify({ mailSent: true }),
    }))

    const result = await apiClient.register('ivy', 'ivy@example.com', 'correct-horse', 'ru')

    expect(result.mailSent).toBe(true)
    expect(authTokenStorage.get()).toBeNull()
    expect(fetch).toHaveBeenCalledWith(expect.stringContaining('/api/auth/register'), expect.objectContaining({
      body: JSON.stringify({ username: 'ivy', email: 'ivy@example.com', password: 'correct-horse', locale: 'ru' }),
    }))
  })

  it('throws ApiRequestError with the JSON code from a forbidden login', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 403,
        text: async () =>
          JSON.stringify({
            code: 'EMAIL_UNVERIFIED',
            message: 'Confirm the email before signing in',
          }),
      }),
    )

    try {
      await apiClient.login('ivy', 'correct-horse')
      throw new Error('login should have failed')
    } catch (error) {
      expect(error).toBeInstanceOf(ApiRequestError)
      expect(error).toMatchObject({
        status: 403,
        code: 'EMAIL_UNVERIFIED',
        message: 'Confirm the email before signing in',
      })
    }
    expect(authTokenStorage.get()).toBeNull()
  })

  it('posts a verification token and accepts no content', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 204,
      text: async () => '',
    })
    vi.stubGlobal('fetch', fetchMock)

    await expect(apiClient.verify('raw-token')).resolves.toBeUndefined()

    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/auth/verify',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ token: 'raw-token' }),
      }),
    )
  })

  it('binds an email without storing a token', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 201,
      text: async () => JSON.stringify({ mailSent: false }),
    })
    vi.stubGlobal('fetch', fetchMock)

    const result = await apiClient.bindEmail('bob', 'correct-horse', 'bob@example.com', 'en')

    expect(result.mailSent).toBe(false)
    expect(authTokenStorage.get()).toBeNull()
    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/auth/bind-email',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          username: 'bob',
          password: 'correct-horse',
          email: 'bob@example.com',
          locale: 'en',
        }),
      }),
    )
  })

  it('resends verification for an email', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 204,
      text: async () => '',
    })
    vi.stubGlobal('fetch', fetchMock)

    await expect(apiClient.resendVerification('ivy@example.com')).resolves.toBeUndefined()

    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/auth/resend-verification',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ email: 'ivy@example.com' }),
      }),
    )
  })

  it('requests a password reset without storing a token', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 204,
      text: async () => '',
    })
    vi.stubGlobal('fetch', fetchMock)

    await expect(apiClient.forgotPassword('ivy@example.com', 'en')).resolves.toBeUndefined()

    expect(authTokenStorage.get()).toBeNull()
    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/auth/forgot-password',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ email: 'ivy@example.com', locale: 'en' }),
      }),
    )
  })

  it('loads connector chat and posts an answer', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        text: async () => JSON.stringify({
          messages: [],
          question: { id: 'q_base_code', paramName: 'base_code', prompt: 'Which value should base_code use?', choices: ['USD'] },
          missingSecrets: [],
          startBlocked: true,
        }),
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        text: async () => JSON.stringify({ messages: [], question: null, missingSecrets: [], startBlocked: false }),
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        text: async () => JSON.stringify({ messages: [], question: null, missingSecrets: [], startBlocked: false, canUndoAnswer: false }),
      })
    vi.stubGlobal('fetch', fetchMock)

    const chat = await apiClient.getConnectorChat('connector-1')
    expect(chat.question?.choices).toEqual(['USD'])
    await apiClient.answerConnectorChat('connector-1', 'q_base_code', 'USD')
    await apiClient.undoConnectorChatAnswer('connector-1')

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      'http://localhost:8080/api/connectors/connector-1/chat',
      expect.objectContaining({ headers: expect.any(Object) }),
    )
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      'http://localhost:8080/api/connectors/connector-1/chat/answers',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ questionId: 'q_base_code', value: 'USD' }),
      }),
    )
    expect(fetchMock).toHaveBeenNthCalledWith(
      3,
      'http://localhost:8080/api/connectors/connector-1/chat/answers/undo',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({}),
      }),
    )
  })

  it('saves a new password from a reset token', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 204,
      text: async () => '',
    })
    vi.stubGlobal('fetch', fetchMock)

    await expect(apiClient.resetPassword('raw-reset', 'new-correct-horse')).resolves.toBeUndefined()

    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:8080/api/auth/reset-password',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ token: 'raw-reset', password: 'new-correct-horse' }),
      }),
    )
  })
})
