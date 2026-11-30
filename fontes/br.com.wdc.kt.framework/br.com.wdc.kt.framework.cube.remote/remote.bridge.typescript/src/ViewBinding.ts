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

  setScope(newScope: Record<string, unknown>) {
    const newRefs = ViewBinding.extractViewIdRefs(newScope)
    this.__referencedViewIds = newRefs

    LangUtils.deleteProperties(this.__scope)
    Object.assign(this.__scope, newScope)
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
