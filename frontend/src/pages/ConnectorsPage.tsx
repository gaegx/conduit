import { type ChangeEvent, type FormEvent, useId, useRef, useState } from 'react'

import { apiClient, type Connector, type ResearchInput } from '../api/client'
import sampleOpenApi from '../fixtures/openweather-current.yaml?raw'
import { useLocale } from '../i18n/locale-context'
import type { MessageKey } from '../i18n/messages'
import { goalRequired } from './docsGoal'

const SAMPLE_MANIFEST_YAML = `apiVersion: connector.diploma/v1
kind: Connector
metadata:
  id: binance-btcusdt
  name: Binance BTCUSDT ticker
  version: "1"
spec:
  transport: http
  source:
    method: GET
    url: https://api.binance.com/api/v3/ticker/price?symbol=BTCUSDT
    headers:
      accept: application/json
  auth:
    type: none
  polling:
    interval: 5s
    timeout: 10s
  output:
    topic: market.binance
  map:
    eventType: BINANCE_TICKER
    fields:
      symbol: "$.symbol"
      price: "$.price"
`

const SECRET_NAME = /^[A-Za-z_][A-Za-z0-9_]*$/

const INTERVALS: { value: string; amount: number; unit: 'second' | 'minute' | 'hour' }[] = [
  { value: '5s', amount: 5, unit: 'second' },
  { value: '30s', amount: 30, unit: 'second' },
  { value: '1m', amount: 1, unit: 'minute' },
  { value: '5m', amount: 5, unit: 'minute' },
  { value: '15m', amount: 15, unit: 'minute' },
  { value: '1h', amount: 1, unit: 'hour' },
]

type CreateMode = 'research' | 'manifest'
type SourceKind = 'openapiUrl' | 'openapiFile' | 'docsUrl' | 'docsText'
type Transport = '' | 'http' | 'websocket'
type ParamRow = { id: number; key: string; value: string }
type FieldError = 'name' | 'source' | 'goal' | 'secret' | 'manifest'

const SOURCE_KINDS: { kind: SourceKind; label: MessageKey }[] = [
  { kind: 'openapiUrl', label: 'sourceOpenapiUrl' },
  { kind: 'openapiFile', label: 'sourceOpenapiFile' },
  { kind: 'docsUrl', label: 'sourceDocsUrl' },
  { kind: 'docsText', label: 'sourceDocsText' },
]

type ConnectorsPageProps = {
  canCancel: boolean
  onCreated: (connector: Connector) => void
  onCancel: () => void
}

export function ConnectorsPage({ canCancel, onCreated, onCancel }: ConnectorsPageProps) {
  const { t, locale } = useLocale()
  const ids = useId()
  const nextParamId = useRef(1)
  const formRef = useRef<HTMLFormElement>(null)

  const [mode, setMode] = useState<CreateMode>('research')
  const [name, setName] = useState('')
  const [sourceKind, setSourceKind] = useState<SourceKind>('openapiUrl')
  const [openapiUrl, setOpenapiUrl] = useState('')
  const [openapiInline, setOpenapiInline] = useState('')
  const [sourceUrl, setSourceUrl] = useState('')
  const [docsText, setDocsText] = useState('')
  const [userIntent, setUserIntent] = useState('')
  const [pollInterval, setPollInterval] = useState('')
  const [transport, setTransport] = useState<Transport>('')
  const [secretName, setSecretName] = useState('')
  const [secretValue, setSecretValue] = useState('')
  const [params, setParams] = useState<ParamRow[]>([])
  const [manifestText, setManifestText] = useState('')
  const [startNow, setStartNow] = useState(true)

  const [errors, setErrors] = useState<Partial<Record<FieldError, string>>>({})
  const [formError, setFormError] = useState('')
  const [pending, setPending] = useState<{ connector: Connector; message: string } | null>(null)
  const [isCreating, setIsCreating] = useState(false)

  const fieldId = (field: string) => `${ids}-${field}`

  function fillExample() {
    setErrors({})
    setFormError('')
    if (mode === 'manifest') {
      setName('Binance BTCUSDT')
      setManifestText(SAMPLE_MANIFEST_YAML)
      return
    }
    setName('OpenWeather Moscow')
    setSourceKind('openapiFile')
    setOpenapiInline(sampleOpenApi)
    setUserIntent('Current weather in Moscow every 60 seconds')
    setPollInterval('')
    setTransport('')
    setSecretName('OPENWEATHER_API_KEY')
    setParams([
      { id: nextParamId.current++, key: 'q', value: 'Moscow' },
      { id: nextParamId.current++, key: 'units', value: 'metric' },
    ])
  }

  function readFile(event: ChangeEvent<HTMLInputElement>, apply: (text: string) => void) {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) {
      return
    }
    file.text().then(apply, () => setFormError(t('fileReadFailed')))
  }

  function sourceValue(): string {
    switch (sourceKind) {
      case 'openapiUrl':
        return openapiUrl.trim()
      case 'openapiFile':
        return openapiInline.trim()
      case 'docsUrl':
        return sourceUrl.trim()
      case 'docsText':
        return docsText.trim()
    }
  }

  function validate(): Partial<Record<FieldError, string>> {
    const next: Partial<Record<FieldError, string>> = {}
    if (mode === 'research' && !sourceValue()) {
      next.source = t('needSource')
    }
    if (!name.trim()) {
      next.name = t('needName')
    }
    if (mode === 'manifest') {
      if (!manifestText.trim()) {
        next.manifest = t('needManifest')
      }
      return next
    }
    if (goalRequired(sourceKind) && !userIntent.trim()) {
      next.goal = t('needGoal')
    }
    const ref = secretName.trim()
    if (secretValue && !ref) {
      next.secret = t('secretPairIncomplete')
    } else if (ref && !SECRET_NAME.test(ref)) {
      next.secret = t('invalidSecretName')
    }
    return next
  }

  function researchInput(): ResearchInput {
    const source = sourceValue()
    const paramsHints = Object.fromEntries(
      params.filter((row) => row.key.trim()).map((row) => [row.key.trim(), row.value.trim()]),
    )
    const ref = secretName.trim()
    return {
      openapiUrl: sourceKind === 'openapiUrl' ? source : undefined,
      openapiInline: sourceKind === 'openapiFile' ? source : undefined,
      sourceUrl: sourceKind === 'docsUrl' ? source : undefined,
      docsText: sourceKind === 'docsText' ? source : undefined,
      userIntent: goalRequired(sourceKind) ? userIntent.trim() : '',
      pollingIntervalHint: pollInterval || undefined,
      transportHint: transport || undefined,
      paramsHints: Object.keys(paramsHints).length > 0 ? paramsHints : undefined,
      credentialsHints: ref ? { secretRef: ref } : undefined,
    }
  }

  async function handleCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setFormError('')
    const found = validate()
    setErrors(found)
    const firstInvalid = (Object.keys(found) as FieldError[])[0]
    if (firstInvalid) {
      formRef.current?.querySelector<HTMLElement>(`[data-field="${firstInvalid}"]`)?.focus()
      return
    }

    setIsCreating(true)
    let created: Connector
    try {
      created =
        mode === 'research'
          ? await apiClient.createConnectorFromResearch(name.trim(), researchInput())
          : await apiClient.createConnectorFromYaml(name.trim(), manifestText)
    } catch (createError) {
      setFormError(createError instanceof Error && createError.message ? createError.message : t('createFailed'))
      setIsCreating(false)
      return
    }

    try {
      const ref = secretName.trim()
      if (mode === 'research' && ref && secretValue) {
        await apiClient.putSecrets(created.id, { [ref]: secretValue })
      }
      if (startNow) {
        await apiClient.startPipeline(created.id)
      }
    } catch (followUpError) {
      setPending({
        connector: created,
        message: followUpError instanceof Error ? followUpError.message : '',
      })
      setIsCreating(false)
      return
    }
    setIsCreating(false)
    onCreated(created)
  }

  const intervalFormat = (amount: number, unit: 'second' | 'minute' | 'hour') =>
    new Intl.NumberFormat(locale, { style: 'unit', unit, unitDisplay: 'long' }).format(amount)

  const errorProps = (field: FieldError) =>
    errors[field]
      ? { 'aria-invalid': true as const, 'aria-describedby': fieldId(`${field}-error`) }
      : {}

  const fieldError = (field: FieldError) =>
    errors[field] ? (
      <p className="field-error" id={fieldId(`${field}-error`)}>
        {errors[field]}
      </p>
    ) : null

  if (pending) {
    return (
      <main className="page page-operate create-page">
        <h1>{t('createConnector')}</h1>
        <div className="error" role="alert">
          <p>
            {t('createdButFailed')} {pending.message}
          </p>
        </div>
        <button type="button" onClick={() => onCreated(pending.connector)}>
          {t('openConnector')}
        </button>
      </main>
    )
  }

  return (
    <main className="page page-operate create-page">
      <header className="create-head">
        <div>
          <h1>{t('createConnector')}</h1>
          <p className="muted">{t('createLead')}</p>
        </div>
        {canCancel ? (
          <button type="button" className="secondary" onClick={onCancel}>
            {t('cancelCreate')}
          </button>
        ) : null}
      </header>

      <div className="create-layout">
        <form ref={formRef} className="create-form" onSubmit={handleCreate} noValidate>
          <fieldset className="choice-grid">
            <legend>{t('methodLegend')}</legend>
            <label className="choice-card">
              <input
                type="radio"
                name={fieldId('mode')}
                checked={mode === 'research'}
                onChange={() => setMode('research')}
              />
              <span>
                <span className="choice-title">
                  {t('methodDocsTitle')} <span className="tag">{t('recommended')}</span>
                </span>
                <span className="choice-lead">{t('methodDocsLead')}</span>
              </span>
            </label>
            <label className="choice-card">
              <input
                type="radio"
                name={fieldId('mode')}
                checked={mode === 'manifest'}
                onChange={() => setMode('manifest')}
              />
              <span>
                <span className="choice-title">{t('methodYamlTitle')}</span>
                <span className="choice-lead">{t('methodYamlLead')}</span>
              </span>
            </label>
          </fieldset>

          {mode === 'research' ? (
            <>
              <section className="form-section" aria-labelledby={fieldId('source-title')}>
                <h2 id={fieldId('source-title')}>{t('sourceSection')}</h2>
                <div className="segmented-control source-kinds" role="group" aria-label={t('sourceKind')}>
                  {SOURCE_KINDS.map((item) => (
                    <button
                      key={item.kind}
                      type="button"
                      aria-pressed={sourceKind === item.kind}
                      onClick={() => setSourceKind(item.kind)}
                    >
                      {t(item.label)}
                    </button>
                  ))}
                </div>

                {sourceKind === 'openapiUrl' ? (
                  <label>
                    {t('openapiUrl')}
                    <input
                      data-field="source"
                      type="url"
                      inputMode="url"
                      value={openapiUrl}
                      onChange={(event) => setOpenapiUrl(event.target.value)}
                      placeholder="https://api.example.com/openapi.yaml"
                      {...errorProps('source')}
                    />
                  </label>
                ) : null}
                {sourceKind === 'openapiFile' ? (
                  <>
                    <div className="label-row">
                      <label htmlFor={fieldId('openapi-inline')}>{t('openapiInline')}</label>
                      <label className="file-button">
                        <input
                          type="file"
                          className="visually-hidden"
                          accept=".yaml,.yml,.json,application/json,application/yaml"
                          onChange={(event) => readFile(event, setOpenapiInline)}
                        />
                        {t('uploadFile')}
                      </label>
                    </div>
                    <textarea
                      id={fieldId('openapi-inline')}
                      data-field="source"
                      rows={10}
                      spellCheck={false}
                      value={openapiInline}
                      onChange={(event) => setOpenapiInline(event.target.value)}
                      placeholder="openapi: 3.0.3"
                      {...errorProps('source')}
                    />
                  </>
                ) : null}
                {sourceKind === 'docsUrl' ? (
                  <label>
                    {t('sourceUrl')}
                    <input
                      data-field="source"
                      type="url"
                      inputMode="url"
                      value={sourceUrl}
                      onChange={(event) => setSourceUrl(event.target.value)}
                      placeholder="https://docs.example.com/api"
                      {...errorProps('source')}
                    />
                  </label>
                ) : null}
                {sourceKind === 'docsText' ? (
                  <label>
                    {t('docsText')}
                    <textarea
                      data-field="source"
                      rows={8}
                      value={docsText}
                      onChange={(event) => setDocsText(event.target.value)}
                      placeholder={t('docsPlaceholder')}
                      {...errorProps('source')}
                    />
                  </label>
                ) : null}
                {fieldError('source')}
                {sourceKind === 'docsUrl' || sourceKind === 'docsText' ? (
                  <p className="field-hint">{t('sourceLlmHint')}</p>
                ) : null}
              </section>

              <section className="form-section" aria-labelledby={fieldId('goal-title')}>
                <h2 id={fieldId('goal-title')}>{t('goalSection')}</h2>
                <label>
                  {t('name')}
                  <input
                    data-field="name"
                    value={name}
                    onChange={(event) => setName(event.target.value)}
                    placeholder={t('namePlaceholder')}
                    autoComplete="off"
                    {...errorProps('name')}
                  />
                </label>
                {fieldError('name')}
                {goalRequired(sourceKind) ? (
                  <>
                    <label>
                      {t('userIntent')}
                      <textarea
                        className="prose-input"
                        data-field="goal"
                        rows={2}
                        value={userIntent}
                        onChange={(event) => setUserIntent(event.target.value)}
                        placeholder={t('userIntentPlaceholder')}
                        aria-describedby={errors.goal ? fieldId('goal-error') : fieldId('goal-hint')}
                        aria-invalid={errors.goal ? true : undefined}
                      />
                    </label>
                    {fieldError('goal') ?? (
                      <p className="field-hint" id={fieldId('goal-hint')}>
                        {t('userIntentHint')}
                      </p>
                    )}
                  </>
                ) : null}
                <div className="field-row">
                  <label>
                    {t('pollingInterval')}
                    <select value={pollInterval} onChange={(event) => setPollInterval(event.target.value)}>
                      <option value="">{t('intervalFromGoal')}</option>
                      {INTERVALS.map((item) => (
                        <option key={item.value} value={item.value}>
                          {intervalFormat(item.amount, item.unit)}
                        </option>
                      ))}
                    </select>
                  </label>
                  <label>
                    {t('transport')}
                    <select value={transport} onChange={(event) => setTransport(event.target.value as Transport)}>
                      <option value="">{t('transportAuto')}</option>
                      <option value="http">{t('transportHttp')}</option>
                      <option value="websocket">{t('transportWs')}</option>
                    </select>
                  </label>
                </div>
              </section>

              <section className="form-section" aria-labelledby={fieldId('access-title')}>
                <h2 id={fieldId('access-title')}>
                  {t('accessSection')} <span className="optional">{t('optional')}</span>
                </h2>
                <p className="section-lead">{t('accessLead')}</p>
                <div className="field-row">
                  <label>
                    {t('secretRef')}
                    <input
                      data-field="secret"
                      value={secretName}
                      onChange={(event) => setSecretName(event.target.value)}
                      placeholder="API_KEY"
                      autoComplete="off"
                      spellCheck={false}
                      {...errorProps('secret')}
                    />
                  </label>
                  <label>
                    {t('secretValue')}
                    <input
                      type="password"
                      value={secretValue}
                      onChange={(event) => setSecretValue(event.target.value)}
                      autoComplete="new-password"
                    />
                  </label>
                </div>
                {fieldError('secret')}
              </section>

              <section className="form-section" aria-labelledby={fieldId('params-title')}>
                <h2 id={fieldId('params-title')}>
                  {t('paramsSection')} <span className="optional">{t('optional')}</span>
                </h2>
                <p className="section-lead">{t('paramsLead')}</p>
                {params.length > 0 ? (
                  <ul className="param-list">
                    {params.map((row, index) => (
                      <li key={row.id} className="param-row">
                        <input
                          aria-label={`${t('paramKey')} ${index + 1}`}
                          placeholder={t('paramKey')}
                          value={row.key}
                          spellCheck={false}
                          onChange={(event) =>
                            setParams((current) =>
                              current.map((item) => (item.id === row.id ? { ...item, key: event.target.value } : item)),
                            )
                          }
                        />
                        <input
                          aria-label={`${t('paramValue')} ${index + 1}`}
                          placeholder={t('paramValue')}
                          value={row.value}
                          onChange={(event) =>
                            setParams((current) =>
                              current.map((item) =>
                                item.id === row.id ? { ...item, value: event.target.value } : item,
                              ),
                            )
                          }
                        />
                        <button
                          type="button"
                          className="ghost"
                          aria-label={`${t('removeParam')} ${index + 1}`}
                          onClick={() => setParams((current) => current.filter((item) => item.id !== row.id))}
                        >
                          ×
                        </button>
                      </li>
                    ))}
                  </ul>
                ) : null}
                <button
                  type="button"
                  className="secondary add-param"
                  onClick={() => setParams((current) => [...current, { id: nextParamId.current++, key: '', value: '' }])}
                >
                  {t('addParam')}
                </button>
              </section>
            </>
          ) : (
            <section className="form-section" aria-labelledby={fieldId('manifest-title')}>
              <h2 id={fieldId('manifest-title')}>{t('manifest')}</h2>
              <label>
                {t('name')}
                <input
                  data-field="name"
                  value={name}
                  onChange={(event) => setName(event.target.value)}
                  placeholder={t('namePlaceholder')}
                  autoComplete="off"
                  {...errorProps('name')}
                />
              </label>
              {fieldError('name')}
              <div className="label-row">
                <label htmlFor={fieldId('manifest')}>{t('manifestYaml')}</label>
                <label className="file-button">
                  <input
                    type="file"
                    className="visually-hidden"
                    accept=".yaml,.yml,application/yaml"
                    onChange={(event) => readFile(event, setManifestText)}
                  />
                  {t('uploadFile')}
                </label>
              </div>
              <textarea
                id={fieldId('manifest')}
                data-field="manifest"
                rows={18}
                spellCheck={false}
                value={manifestText}
                onChange={(event) => setManifestText(event.target.value)}
                placeholder="apiVersion: connector.diploma/v1"
                {...errorProps('manifest')}
              />
              {fieldError('manifest')}
            </section>
          )}

          {formError ? (
            <p className="error" role="alert">
              {formError}
            </p>
          ) : null}

          <div className="form-footer">
            <label className="check">
              <input type="checkbox" checked={startNow} onChange={(event) => setStartNow(event.target.checked)} />
              {t('startNow')}
            </label>
            <button type="submit" disabled={isCreating}>
              {isCreating ? t('creating') : startNow ? t('createAndStart') : t('createConnector')}
            </button>
          </div>
        </form>

        <aside className="create-aside" aria-labelledby={fieldId('next-title')}>
          <h2 id={fieldId('next-title')}>{t('nextTitle')}</h2>
          <ol className="next-steps">
            {mode === 'research' ? (
              <>
                <li>{t('nextDocs1')}</li>
                <li>{t('nextDocs2')}</li>
                <li>{t('nextDocs3')}</li>
                <li>{t('nextDocs4')}</li>
              </>
            ) : (
              <>
                <li>{t('nextYaml1')}</li>
                <li>{t('nextDocs3')}</li>
                <li>{t('nextDocs4')}</li>
              </>
            )}
          </ol>
          <button type="button" className="secondary" onClick={fillExample}>
            {t('useExample')}
          </button>
        </aside>
      </div>
    </main>
  )
}
