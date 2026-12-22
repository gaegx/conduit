export type RecordWindow = 'minute' | 'hour' | 'day'

export function recordsPath(connectorId: string, window: RecordWindow): string {
  return `/api/connectors/${connectorId}/records?window=${window}`
}
