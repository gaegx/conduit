import type { MessageKey } from '../i18n/messages'

export function resetFormError(password: string, confirmation: string): MessageKey | null {
  if (password.length < 10 || password.length > 72) {
    return 'resetPasswordShort'
  }
  if (password !== confirmation) {
    return 'resetPasswordMismatch'
  }
  return null
}
