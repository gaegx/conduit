import { describe, expect, it } from 'vitest'

import { publicAuthPath } from './publicPath'

describe('publicAuthPath', () => {
  it('opens verification, forgot-password, and reset without a session', () => {
    expect(publicAuthPath('/verify')).toBe('verify')
    expect(publicAuthPath('/forgot-password')).toBe('forgot')
    expect(publicAuthPath('/reset')).toBe('reset')
    expect(publicAuthPath('/')).toBeNull()
  })
})
