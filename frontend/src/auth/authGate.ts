import { ApiRequestError } from '../api/client'

export type AuthGate = 'unverified' | 'emailRequired' | 'invalid'

export function authGate(error: unknown): AuthGate {
  if (error instanceof ApiRequestError) {
    if (error.code === 'EMAIL_UNVERIFIED') {
      return 'unverified'
    }
    if (error.code === 'EMAIL_REQUIRED') {
      return 'emailRequired'
    }
  }
  return 'invalid'
}
