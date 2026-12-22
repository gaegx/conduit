import { describe, expect, it } from 'vitest'

import { goalRequired } from './docsGoal'

describe('goalRequired', () => {
  it('does not require a goal when documentation is pasted as text', () => {
    expect(goalRequired('docsText')).toBe(false)
  })

  it('still requires a goal for OpenAPI and a documentation URL', () => {
    expect(goalRequired('openapiUrl')).toBe(true)
    expect(goalRequired('docsUrl')).toBe(true)
  })
})
