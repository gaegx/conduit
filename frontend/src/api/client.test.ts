import { beforeEach, describe, expect, it, vi } from 'vitest'

import { apiClient, authTokenStorage } from './client'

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
})
