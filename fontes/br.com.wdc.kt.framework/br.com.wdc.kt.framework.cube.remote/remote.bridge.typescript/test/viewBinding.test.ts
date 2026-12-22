import { describe, expect, it } from 'vitest'
import { ViewBinding } from '../src/ViewBinding'

describe('ViewBinding', () => {
  it('refers to the views of its ViewId fields and of its ViewIds lists', () => {
    const binding = new ViewBinding('c0ffee000001:0')
    binding.setScope({
      count: 2,
      detailViewId: 'c0ffee000003:0',
      rowsViewIds: ['c0ffee000002:0', 'c0ffee000002:1'],
      emptyViewId: '',
      noneViewIds: [],
    })
    expect([...binding.getReferencedViewIds()].sort()).toEqual(['c0ffee000002:0', 'c0ffee000002:1', 'c0ffee000003:0'])
  })

  it('lets go of a row the new scope no longer lists', () => {
    const binding = new ViewBinding('c0ffee000001:0')
    binding.setScope({ rowsViewIds: ['c0ffee000002:0', 'c0ffee000002:1'] })
    binding.setScope({ rowsViewIds: ['c0ffee000002:1'] })
    expect([...binding.getReferencedViewIds()]).toEqual(['c0ffee000002:1'])
  })

  it('keeps its own scope, changed in place and given back', () => {
    const binding = new ViewBinding('c0ffee000001:0')
    binding.setScope({ contentViewId: 'c0ffee000003:0', error: 'lost' })
    const scope = binding.getScope()
    scope.error = undefined
    binding.setScope(scope)
    expect(binding.getScope().contentViewId).toBe('c0ffee000003:0')
    expect([...binding.getReferencedViewIds()]).toEqual(['c0ffee000003:0'])
  })
})
