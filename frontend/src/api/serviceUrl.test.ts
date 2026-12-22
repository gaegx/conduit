import { describe, expect, it } from 'vitest'

import { resolveServiceUrl } from './serviceUrl'

describe('resolveServiceUrl', () => {
  it('uses the page origin when the compose build leaves the API base empty', () => {
    const url = resolveServiceUrl(
      '/api/executions/execution-123/stream',
      '',
      'http://185.209.222.190:5173',
    )

    expect(url.toString()).toBe('http://185.209.222.190:5173/api/executions/execution-123/stream')
  })

  it('keeps an absolute service base for local development', () => {
    const url = resolveServiceUrl('/api/metrics', 'http://localhost:8082', 'http://localhost:5173')

    expect(url.toString()).toBe('http://localhost:8082/api/metrics')
  })
})
