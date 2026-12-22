import type { PipelineExecution } from '../api/client'

export type ConnectorState =
  | 'draft'
  | 'building'
  | 'needsInput'
  | 'needsApproval'
  | 'failed'
  | 'live'
  | 'quiet'

export const QUIET_AFTER_MS = 5 * 60 * 1000

export function deriveConnectorState(
  pipeline: PipelineExecution | null,
  lastRecordAt: number | null,
  now: number,
): ConnectorState {
  if (!pipeline) {
    return 'draft'
  }
  switch (pipeline.status) {
    case 'WAITING_INPUT':
      return 'needsInput'
    case 'WAITING_APPROVAL':
      return 'needsApproval'
    case 'FAILED':
      return 'failed'
    case 'SUCCESS':
      return lastRecordAt != null && now - lastRecordAt <= QUIET_AFTER_MS ? 'live' : 'quiet'
    default:
      return 'building'
  }
}

export function failedStage(pipeline: PipelineExecution | null): string | null {
  return pipeline?.stages.find((stage) => stage.status === 'FAILED')?.name ?? pipeline?.currentStage ?? null
}
