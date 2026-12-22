import { useState } from 'react'

import { LanguageSwitch } from '../components/LanguageSwitch'
import { useLocale } from '../i18n/locale-context'
import type { MessageKey } from '../i18n/messages'

const STAGES: { name: string; detail: MessageKey }[] = [
  { name: 'RESEARCH', detail: 'stageResearch' },
  { name: 'AI_GENERATE', detail: 'stageGenerate' },
  { name: 'VALIDATE', detail: 'stageValidate' },
  { name: 'AI_REVIEW', detail: 'stageReview' },
  { name: 'BUILD', detail: 'stageBuild' },
  { name: 'SANDBOX', detail: 'stageSandbox' },
  { name: 'TEST', detail: 'stageTest' },
  { name: 'ANALYZE', detail: 'stageAnalyze' },
  { name: 'QUALITY_GATES', detail: 'stageGates' },
  { name: 'APPROVAL', detail: 'stageApproval' },
  { name: 'DEPLOY', detail: 'stageDeploy' },
  { name: 'RUNNING', detail: 'stageRunning' },
]

type LandingPageProps = {
  onSignIn: () => void
}

export function LandingPage({ onSignIn }: LandingPageProps) {
  const { t } = useLocale()
  const [selected, setSelected] = useState(0)
  const stage = STAGES[selected]

  return (
    <div className="site">
      <a className="skip-link" href="#content">
        {t('skip')}
      </a>
      <header className="site-header">
        <a className="brand" href="#content">
          <img className="brand-mark" src="/favicon.svg" alt="" />
          <span>
            {t('product')}
            <small>{t('descriptor')}</small>
          </span>
        </a>
        <nav aria-label={t('product')}>
          <a href="#pipeline">{t('navPipeline')}</a>
          <a href="#trust">{t('navTrust')}</a>
          <a href="#control">{t('navControl')}</a>
        </nav>
        <div className="header-actions">
          <LanguageSwitch />
          <button type="button" onClick={onSignIn}>
            {t('signIn')}
          </button>
        </div>
      </header>

      <main id="content" tabIndex={-1}>
        <section className="hero">
          <div className="hero-copy">
            <h1 id="hero-title" tabIndex={-1}>
              {t('heroTitle')}
            </h1>
            <p>{t('heroLead')}</p>
            <div className="hero-actions">
              <button type="button" onClick={onSignIn}>
                {t('signIn')}
              </button>
              <a className="button-link" href="#pipeline">
                {t('seePipeline')}
              </a>
            </div>
          </div>

          <aside className="stage-panel" aria-label={t('illustration')}>
            <p className="panel-note">{t('illustration')}</p>
            <ol className="stage-rail">
              {STAGES.map((item, index) => (
                <li key={item.name}>
                  <button
                    type="button"
                    className={index === selected ? 'stage-pick is-active' : 'stage-pick'}
                    aria-pressed={index === selected}
                    onClick={() => setSelected(index)}
                  >
                    <span>{String(index + 1).padStart(2, '0')}</span>
                    {item.name}
                  </button>
                </li>
              ))}
            </ol>
            <div className="stage-readout" key={stage.name}>
              <strong>{stage.name}</strong>
              <p>{t(stage.detail)}</p>
            </div>
          </aside>
        </section>

        <section className="band" id="pipeline">
          <h2>{t('howTitle')}</h2>
          <p className="band-lead">{t('howLead')}</p>
          <ol className="stage-story">
            {STAGES.map((item) => (
              <li key={item.name}>
                <strong>{item.name}</strong>
                <p>{t(item.detail)}</p>
              </li>
            ))}
          </ol>
        </section>

        <section className="band band-ink" id="trust">
          <h2>{t('trustTitle')}</h2>
          <p className="band-lead">{t('trustLead')}</p>
          <div className="trust-grid">
            <article>
              <h3>{t('trustDigest')}</h3>
              <p>{t('trustDigestBody')}</p>
            </article>
            <article>
              <h3>{t('trustSecrets')}</h3>
              <p>{t('trustSecretsBody')}</p>
            </article>
            <article>
              <h3>{t('trustResearch')}</h3>
              <p>{t('trustResearchBody')}</p>
            </article>
          </div>
        </section>

        <section className="band" id="control">
          <h2>{t('controlTitle')}</h2>
          <p className="band-lead">{t('controlLead')}</p>
          <div className="trust-grid">
            <article>
              <h3>{t('controlDocs')}</h3>
              <p>{t('controlDocsBody')}</p>
            </article>
            <article>
              <h3>{t('controlYaml')}</h3>
              <p>{t('controlYamlBody')}</p>
            </article>
            <article>
              <h3>{t('controlOps')}</h3>
              <p>{t('controlOpsBody')}</p>
            </article>
          </div>
        </section>

        <section className="close-band">
          <h2>{t('closeTitle')}</h2>
          <p>{t('closeLead')}</p>
          <button type="button" onClick={onSignIn}>
            {t('signIn')}
          </button>
        </section>
      </main>

      <footer className="site-footer">
        <strong>{t('product')}</strong>
        <p>{t('footerNote')}</p>
      </footer>
    </div>
  )
}
