import type { PipelineExecution } from '../api/client'
import { useLocale } from '../i18n/locale-context'
import { STAGE_DESCRIPTIONS, STATUS_LABELS, stageLabel } from './stages'

type PipelineViewProps = {
  pipeline: PipelineExecution | null
}

export function PipelineProgress({ pipeline }: PipelineViewProps) {
  const { t } = useLocale()
  if (!pipeline) {
    return null
  }
  const done = pipeline.stages.filter((stage) => stage.status === 'SUCCESS').length

  return (
    <div className="pipeline-progress">
      <ol aria-label={t('pipeline')}>
        {pipeline.stages.map((stage) => (
          <li
            key={stage.name}
            className={`progress-seg is-${stage.status.toLowerCase()}`}
            title={`${stageLabel(t, stage.name)} · ${t(STATUS_LABELS[stage.status] ?? 'statusPending')}`}
          >
            <span className="visually-hidden">
              {stageLabel(t, stage.name)}: {t(STATUS_LABELS[stage.status] ?? 'statusPending')}
            </span>
          </li>
        ))}
      </ol>
      <p className="meta-line">
        {done}/{pipeline.stages.length} · {t('currentStage')}: {stageLabel(t, pipeline.currentStage)}
      </p>
    </div>
  )
}

export function PipelineSteps({ pipeline }: PipelineViewProps) {
  const { t } = useLocale()
  if (!pipeline) {
    return <p className="muted">{t('noPipeline')}</p>
  }

  return (
    <ol className="pipeline-steps">
      {pipeline.stages.map((stage) => {
        const description = STAGE_DESCRIPTIONS[stage.name]
        const current = stage.name === pipeline.currentStage
        return (
          <li
            key={stage.name}
            className={`pipeline-step is-${stage.status.toLowerCase()}`}
            aria-current={current ? 'step' : undefined}
          >
            <span className="step-dot" aria-hidden="true" />
            <div className="step-body">
              <div className="step-head">
                <strong>{stageLabel(t, stage.name)}</strong>
                <span className="step-status">{t(STATUS_LABELS[stage.status] ?? 'statusPending')}</span>
              </div>
              {description ? <p>{t(description)}</p> : null}
              {stage.errorSummary ? <p className="step-error">{stage.errorSummary}</p> : null}
            </div>
          </li>
        )
      })}
    </ol>
  )
}
