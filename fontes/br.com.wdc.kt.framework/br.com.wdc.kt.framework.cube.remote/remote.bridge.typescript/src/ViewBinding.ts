import * as LangUtils from './utils/LangUtils.js'
import { NOOP_VOID } from './constants.js'

/** Holds one view's scope, as the server last published it. */
export class ViewBinding {
  private readonly __svid: string
  private readonly __scope: Record<string, unknown> = {}
  private __referencedViewIds: Set<string> = new Set()

  /** Repaints the view; set by the technology binding that draws it, called when a new scope arrives. */
  forceUpdate = NOOP_VOID

  constructor(svid: string) {
    this.__svid = svid
  }

  getId() {
    return this.__svid
  }

  getScope() {
    return this.__scope
  }

  getReferencedViewIds() {
    return this.__referencedViewIds
  }

  /**
   * Takes a scope from the host: the whole one replaces what the view had; a patch (`"~": true`) is merged field by
   * field — a field present replaces the one before, `null` removes it, an absent one stays.
   */
  setScope(newScope: Record<string, unknown>) {
    if (newScope['~'] === true) {
      for (const key in newScope) {
        if (key === '~') continue
        const value = newScope[key]
        if (value === null) delete this.__scope[key]
        else this.__scope[key] = value
      }
    } else if (newScope !== this.__scope) {
      // the view's own scope, given back after a change made in place, is kept as it is
      LangUtils.deleteProperties(this.__scope)
      Object.assign(this.__scope, newScope)
    }
    this.__referencedViewIds = ViewBinding.extractViewIdRefs(this.__scope)
    this.forceUpdate()
  }

  /** The views the scope refers to — a `<name>ViewId` holds one, a `<name>ViewIds` a list — kept while it does. */
  private static extractViewIdRefs(scope: Record<string, unknown>): Set<string> {
    const refs = new Set<string>()
    for (const key in scope) {
      const value = scope[key]
      if (key.endsWith('ViewId')) {
        if (typeof value === 'string' && value.length > 0) {
          refs.add(value)
        }
      } else if (key.endsWith('ViewIds') && Array.isArray(value)) {
        for (const item of value) {
          if (typeof item === 'string' && item.length > 0) {
            refs.add(item)
          }
        }
      }
    }
    return refs
  }
}
