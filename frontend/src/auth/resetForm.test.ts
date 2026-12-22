import { describe, expect, it } from 'vitest'

import { resetFormError } from './resetForm'

describe('resetFormError', () => {
  it('rejects a short password and a mismatched confirmation', () => {
    expect(resetFormError('short', 'short')).toBe('resetPasswordShort')
    expect(resetFormError('new-correct-horse', 'other-password')).toBe('resetPasswordMismatch')
    expect(resetFormError('new-correct-horse', 'new-correct-horse')).toBeNull()
  })
})
