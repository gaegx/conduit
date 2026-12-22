import { useEffect, useState } from 'react'

import { apiClient, type RecordsResponse } from '../api/client'
import type { RecordWindow } from '../api/recordsWindow'

const REFRESH_MS = 15_000

export function useRecords(connectorId: string, window: RecordWindow, failedMessage: string) {
  const [records, setRecords] = useState<RecordsResponse | null>(null)
  const [error, setError] = useState('')
  const [loaded, setLoaded] = useState(false)

  useEffect(() => {
    let cancelled = false
    async function load() {
      try {
        const next = await apiClient.listRecords(connectorId, window)
        if (!cancelled) {
          setRecords(next)
          setError('')
        }
      } catch (loadError) {
        if (!cancelled) {
          setError(loadError instanceof Error && loadError.message ? loadError.message : failedMessage)
        }
      } finally {
        if (!cancelled) {
          setLoaded(true)
        }
      }
    }
    void load()
    const timer = setInterval(() => void load(), REFRESH_MS)
    return () => {
      cancelled = true
      clearInterval(timer)
    }
  }, [connectorId, failedMessage, window])

  return { records, error, loaded }
}

export function useNow(intervalMs = 5_000): number {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), intervalMs)
    return () => clearInterval(timer)
  }, [intervalMs])
  return now
}
