import { useEffect, useMemo, useState, type ReactNode } from 'react'

import { LocaleContext, type LocaleContextValue } from './locale-context'
import { messages, type Locale } from './messages'

const STORAGE_KEY = 'conduit.locale'

function readStoredLocale(): Locale {
  const stored = globalThis.localStorage?.getItem(STORAGE_KEY)
  return stored === 'ru' || stored === 'en' ? stored : 'en'
}

export function LocaleProvider({ children }: { children: ReactNode }) {
  const [locale, setLocaleState] = useState<Locale>(readStoredLocale)

  useEffect(() => {
    document.documentElement.lang = locale
    globalThis.localStorage?.setItem(STORAGE_KEY, locale)
  }, [locale])

  const value = useMemo<LocaleContextValue>(
    () => ({
      locale,
      setLocale: setLocaleState,
      t: (key) => messages[locale][key],
    }),
    [locale],
  )

  return <LocaleContext.Provider value={value}>{children}</LocaleContext.Provider>
}
