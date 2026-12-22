import type { Locale } from '../i18n/messages'

export function formatTime(locale: Locale, ts: number): string {
  if (!Number.isFinite(ts)) {
    return ''
  }
  return new Intl.DateTimeFormat(locale, {
    day: '2-digit',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  }).format(ts)
}

export function formatAgo(locale: Locale, ts: number, now: number): string {
  const seconds = Math.round((ts - now) / 1000)
  const format = new Intl.RelativeTimeFormat(locale, { numeric: 'auto' })
  if (Math.abs(seconds) < 60) {
    return format.format(seconds, 'second')
  }
  const minutes = Math.round(seconds / 60)
  if (Math.abs(minutes) < 60) {
    return format.format(minutes, 'minute')
  }
  const hours = Math.round(minutes / 60)
  if (Math.abs(hours) < 24) {
    return format.format(hours, 'hour')
  }
  return format.format(Math.round(hours / 24), 'day')
}

export function formatCount(locale: Locale, value: number): string {
  return new Intl.NumberFormat(locale).format(value)
}
