import { useEffect } from 'react'

import { API_BASE_URL, type PipelineStage, type ResearchResult } from '../api/client'
import { resolveServiceUrl } from '../api/serviceUrl'

type PipelineSseHandlers = {
  executionId?: string
  token: string | null
  onStageUpdated: (stage: PipelineStage) => void
  onExecutionFinished: (event: { executionId: string; status: string }) => void
  onExecutionUpdated?: (event: { executionId: string; status: string }) => void
  onResearchNeedsInput?: (payload: ResearchResult) => void
  onLogAppend: (event: { stage: string; payload: unknown }) => void
  onError?: () => void
}

export function buildPipelineSseUrl(executionId: string, token: string): string {
  const url = resolveServiceUrl(`/api/executions/${executionId}/stream`, API_BASE_URL)
  url.searchParams.set('token', token)
  return url.toString()
}

export function usePipelineSse({
  executionId,
  token,
  onStageUpdated,
  onExecutionFinished,
  onExecutionUpdated,
  onResearchNeedsInput,
  onLogAppend,
  onError,
}: PipelineSseHandlers): void {
  useEffect(() => {
    if (!executionId || !token) {
      return
    }

    const source = new EventSource(buildPipelineSseUrl(executionId, token))

    source.addEventListener('stage.updated', (event) => {
      onStageUpdated(JSON.parse(event.data) as PipelineStage)
    })
    source.addEventListener('execution.finished', (event) => {
      onExecutionFinished(JSON.parse(event.data) as { executionId: string; status: string })
    })
    source.addEventListener('execution.updated', (event) => {
      onExecutionUpdated?.(JSON.parse(event.data) as { executionId: string; status: string })
    })
    source.addEventListener('research.needs_input', (event) => {
      onResearchNeedsInput?.(JSON.parse(event.data) as ResearchResult)
    })
    source.addEventListener('log.append', (event) => {
      onLogAppend(JSON.parse(event.data) as { stage: string; payload: unknown })
    })
    source.onerror = () => {
      onError?.()
    }

    return () => {
      source.close()
    }
  }, [
    executionId,
    onError,
    onExecutionFinished,
    onExecutionUpdated,
    onLogAppend,
    onResearchNeedsInput,
    onStageUpdated,
    token,
  ])
}
