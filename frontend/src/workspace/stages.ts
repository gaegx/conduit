import type { MessageKey } from '../i18n/messages'

export const STAGE_LABELS: Record<string, MessageKey> = {
  RESEARCH: 'labelResearch',
  AI_GENERATE: 'labelGenerate',
  VALIDATE: 'labelValidate',
  AI_REVIEW: 'labelReview',
  BUILD: 'labelBuild',
  SANDBOX: 'labelSandbox',
  TEST: 'labelTest',
  ANALYZE: 'labelAnalyze',
  QUALITY_GATES: 'labelGates',
  APPROVAL: 'labelApproval',
  DEPLOY: 'labelDeploy',
  RUNNING: 'labelRunning',
}

export const STAGE_DESCRIPTIONS: Record<string, MessageKey> = {
  RESEARCH: 'stageResearch',
  AI_GENERATE: 'stageGenerate',
  VALIDATE: 'stageValidate',
  AI_REVIEW: 'stageReview',
  BUILD: 'stageBuild',
  SANDBOX: 'stageSandbox',
  TEST: 'stageTest',
  ANALYZE: 'stageAnalyze',
  QUALITY_GATES: 'stageGates',
  APPROVAL: 'stageApproval',
  DEPLOY: 'stageDeploy',
  RUNNING: 'stageRunning',
}

export const STATUS_LABELS: Record<string, MessageKey> = {
  SUCCESS: 'statusSuccess',
  RUNNING: 'statusRunning',
  WAITING: 'statusWaiting',
  PENDING: 'statusPending',
  SKIPPED: 'statusSkipped',
  FAILED: 'statusFailed',
}

const STAGE_TRANSITION = /^Stage ([A-Z_]+) ([A-Z_]+)$/

export function logMessage(t: (key: MessageKey) => string, message: string): { text: string; transition: boolean } {
  const match = STAGE_TRANSITION.exec(message)
  const statusKey = match ? STATUS_LABELS[match[2]] : undefined
  if (statusKey) {
    return { text: t(statusKey), transition: true }
  }
  const bareStatus = STATUS_LABELS[message.trim().toUpperCase()]
  return { text: bareStatus ? t(bareStatus) : message, transition: false }
}

export function stageLabel(t: (key: MessageKey) => string, stage: string | null | undefined): string {
  if (!stage) {
    return ''
  }
  const key = STAGE_LABELS[stage]
  return key ? t(key) : stage
}
