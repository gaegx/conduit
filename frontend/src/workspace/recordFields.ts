import type { CollectedRecord } from '../api/client'

export type RecordRow = {
  key: string
  ts: number
  fields: Record<string, string>
  raw: string
}

const MAX_COLUMNS = 6

function cell(value: unknown): string {
  if (value == null) {
    return ''
  }
  if (typeof value === 'object') {
    return JSON.stringify(value)
  }
  return String(value)
}

function parsePayload(payload: string): Record<string, string> | null {
  try {
    const parsed: unknown = JSON.parse(payload)
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return null
    }
    const fields: Record<string, string> = {}
    for (const [name, value] of Object.entries(parsed)) {
      fields[name] = cell(value)
    }
    return fields
  } catch {
    return null
  }
}

export function toRecordRows(records: CollectedRecord[]): RecordRow[] {
  return records
    .map((record, index) => ({
      key: `${record.ts}-${record.executionId}-${index}`,
      ts: Date.parse(record.ts),
      fields: parsePayload(record.payload) ?? {},
      raw: record.payload,
    }))
    .sort((a, b) => b.ts - a.ts)
}

export function recordColumns(rows: RecordRow[]): string[] {
  const seen: string[] = []
  for (const row of rows.slice(0, 50)) {
    for (const name of Object.keys(row.fields)) {
      if (!seen.includes(name)) {
        seen.push(name)
      }
    }
  }
  return seen.slice(0, MAX_COLUMNS)
}
