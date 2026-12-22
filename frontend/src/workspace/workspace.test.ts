import { describe, expect, it } from 'vitest'
import { logMessage } from './stages'

import type { CollectedRecord, PipelineExecution } from '../api/client'
import { deriveConnectorState, QUIET_AFTER_MS } from './connectorState'
import { recordColumns, toRecordRows } from './recordFields'

function pipeline(status: string): PipelineExecution {
  return {
    executionId: 'e1',
    connectorId: 'c1',
    versionId: 'v1',
    status,
    currentStage: 'RUNNING',
    stages: [],
  }
}

describe('deriveConnectorState', () => {
  const now = Date.parse('2026-12-20T14:00:00Z')

  it('treats a connector without an execution as a draft', () => {
    expect(deriveConnectorState(null, null, now)).toBe('draft')
  })

  it('maps pipeline pauses to the action the operator owes', () => {
    expect(deriveConnectorState(pipeline('WAITING_INPUT'), null, now)).toBe('needsInput')
    expect(deriveConnectorState(pipeline('WAITING_APPROVAL'), null, now)).toBe('needsApproval')
    expect(deriveConnectorState(pipeline('FAILED'), null, now)).toBe('failed')
    expect(deriveConnectorState(pipeline('RUNNING'), null, now)).toBe('building')
  })

  it('calls a deployed connector live only while records keep arriving', () => {
    expect(deriveConnectorState(pipeline('SUCCESS'), now - 10_000, now)).toBe('live')
    expect(deriveConnectorState(pipeline('SUCCESS'), now - QUIET_AFTER_MS - 1, now)).toBe('quiet')
    expect(deriveConnectorState(pipeline('SUCCESS'), null, now)).toBe('quiet')
  })
})

describe('record rows', () => {
  const records: CollectedRecord[] = [
    {
      ts: '2026-12-20T14:00:00Z',
      connectorId: 'c1',
      executionId: 'e1',
      stage: 'RUNNING',
      eventType: 'BINANCE_TICKER',
      topic: 't',
      payload: '{"symbol":"BTCUSDT","price":"97000.1"}',
    },
    {
      ts: '2026-12-20T14:00:05Z',
      connectorId: 'c1',
      executionId: 'e1',
      stage: 'RUNNING',
      eventType: 'BINANCE_TICKER',
      topic: 't',
      payload: 'not json',
    },
  ]

  it('puts the newest record first and keeps unparsed payloads raw', () => {
    const rows = toRecordRows(records)
    expect(rows[0].raw).toBe('not json')
    expect(rows[0].fields).toEqual({})
    expect(rows[1].fields).toEqual({ symbol: 'BTCUSDT', price: '97000.1' })
  })

  it('derives columns from payload fields', () => {
    expect(recordColumns(toRecordRows(records))).toEqual(['symbol', 'price'])
  })
})

describe('logMessage', () => {
  const t = (key: string) => `t:${key}`

  it('localizes stage transitions', () => {
    expect(logMessage(t, 'Stage DEPLOY SUCCESS')).toEqual({ text: 't:statusSuccess', transition: true })
  })

  it('localizes bare sandbox statuses', () => {
    expect(logMessage(t, 'running')).toEqual({ text: 't:statusRunning', transition: false })
  })

  it('keeps other messages verbatim', () => {
    expect(logMessage(t, 'sandbox exited with 1')).toEqual({ text: 'sandbox exited with 1', transition: false })
  })
})
