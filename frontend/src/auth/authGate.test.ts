import { describe, expect, it } from 'vitest'

import { ApiRequestError } from '../api/client'
import { authGate } from './authGate'

describe('authGate', () => {
  it('maps an unverified login to the verification gate', () => {
    const error = new ApiRequestError('Confirm the email before signing in', 403, 'EMAIL_UNVERIFIED')
    expect(authGate(error)).toBe('unverified')
  })

  it('maps a missing-email login to the bind-email gate', () => {
    const error = new ApiRequestError('Add an email before signing in', 403, 'EMAIL_REQUIRED')
    expect(authGate(error)).toBe('emailRequired')
  })

  it('maps other errors to invalid', () => {
    expect(authGate(new ApiRequestError('Invalid credentials', 401, 'INVALID_CREDENTIALS'))).toBe('invalid')
    expect(authGate(new Error('network down'))).toBe('invalid')
  })
})
