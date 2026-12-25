import { describe, expect, it } from 'vitest'
import { ViewBinding } from '../src/ViewBinding'

describe('ViewBinding', () => {
  it('keeps its own scope, changed in place and given back', () => {
    const binding = new ViewBinding('c0ffee000001:0')
    binding.setScope({ contentViewId: 'c0ffee000003:0', error: 'lost' })
    const scope = binding.getScope()
    scope.error = undefined
    binding.setScope(scope)
    expect(binding.getScope().contentViewId).toBe('c0ffee000003:0')
  })
})
