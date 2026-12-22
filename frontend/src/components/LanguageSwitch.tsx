import { useLocale } from '../i18n/locale-context'

export function LanguageSwitch() {
  const { locale, setLocale, t } = useLocale()

  return (
    <div className="lang-switch" role="group" aria-label={t('language')}>
      <button
        type="button"
        className={locale === 'en' ? 'lang-active' : 'ghost'}
        aria-pressed={locale === 'en'}
        onClick={() => setLocale('en')}
      >
        {t('english')}
      </button>
      <button
        type="button"
        className={locale === 'ru' ? 'lang-active' : 'ghost'}
        aria-pressed={locale === 'ru'}
        onClick={() => setLocale('ru')}
      >
        {t('russian')}
      </button>
    </div>
  )
}
