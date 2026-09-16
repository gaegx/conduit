import type { PipelineExecution, PipelineStage } from '../api/client'

type PipelineStripProps = {
  pipeline: PipelineExecution | null
}

const STATUS_LABELS: Record<string, string> = {
  SUCCESS: 'Success',
  RUNNING: 'Running',
  WAITING: 'Waiting',
  PENDING: 'Pending',
  SKIPPED: 'Skipped',
  FAILED: 'Failed',
}

function statusClass(stage: PipelineStage): string {
  return `stage stage-${stage.status.toLowerCase()}`
}

export function PipelineStrip({ pipeline }: PipelineStripProps) {
  if (!pipeline) {
    return <p>No pipeline execution yet. Start one to see stages.</p>
  }

  return (
    <section>
      <div className="pipeline-summary">
        <strong>{pipeline.status}</strong>
        <span>Current: {pipeline.currentStage}</span>
        <span>Execution: {pipeline.executionId}</span>
      </div>
      <div className="pipeline-strip">
        {pipeline.stages.map((stage) => (
          <div className={statusClass(stage)} key={stage.name}>
            <strong>{stage.name}</strong>
            <span>{STATUS_LABELS[stage.status] ?? stage.status}</span>
          </div>
        ))}
      </div>
    </section>
  )
}
