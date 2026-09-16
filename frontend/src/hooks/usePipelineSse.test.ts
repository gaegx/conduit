import { describe, expect, it } from 'vitest'

import { buildPipelineSseUrl } from './usePipelineSse'

describe('buildPipelineSseUrl', () => {
  it('puts the JWT in a token query parameter for native EventSource', () => {
    const url = buildPipelineSseUrl('execution-123', 'jwt token')

    expect(url).toBe('http://localhost:8080/api/executions/execution-123/stream?token=jwt+token')
  })
})
