import { describe, expect, it } from 'vitest'

import { recordsPath } from './recordsWindow'

describe('recordsPath', () => {
  it('asks for the selected rolling window', () => {
    expect(recordsPath('connector-1', 'hour')).toBe('/api/connectors/connector-1/records?window=hour')
  })
})
