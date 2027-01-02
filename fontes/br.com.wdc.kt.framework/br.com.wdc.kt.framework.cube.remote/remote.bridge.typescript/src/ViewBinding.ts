import * as LangUtils from './utils/LangUtils.js'
import { NOOP_VOID } from './constants.js'

/** The field that marks a scope as a patch of the one before (`"~": true`). */
export const PATCH = '~'

/** Holds one view's scope, as the server last published it. */
export class ViewBinding {
  private readonly __svid: string
  private readonly __scope: Record<string, unknown> = {}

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

  /**
   * Holds what the user typed in a field of the form as the scope's value of it (`null` none), and repaints: a value
   * the host writes back that differs from what was typed is then a change the view sees.
   */
  setField(name: string, value: unknown) {
    if (value === null || value === undefined) delete this.__scope[name]
    else this.__scope[name] = value
    this.forceUpdate()
  }

  /**
   * Takes a scope from the host: the whole one replaces what the view had; a patch (`"~": true`) is merged field by
   * field — a field present replaces the one before, `null` removes it, an absent one stays.
   */
  setScope(newScope: Record<string, unknown>) {
    if (newScope[PATCH] === true) {
      for (const key in newScope) {
        if (key === PATCH) continue
        const value = newScope[key]
        if (value === null) delete this.__scope[key]
        else this.__scope[key] = value
      }
    } else if (newScope !== this.__scope) {
      // the view's own scope, given back after a change made in place, is kept as it is
      LangUtils.deleteProperties(this.__scope)
      Object.assign(this.__scope, newScope)
      delete this.__scope[PATCH]
    }
    this.forceUpdate()
  }
}
