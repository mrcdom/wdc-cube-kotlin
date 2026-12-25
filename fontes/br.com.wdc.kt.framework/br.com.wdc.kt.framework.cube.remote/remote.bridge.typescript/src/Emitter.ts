/**
 * A generated emitter class: made for a view, it sends that view's events; its `CLASS_ID` names the views of its scope,
 * and its `state` field (a type, with no value) the scope's state. A technology binding registers a view under it and
 * binds a view with it, so that one name gives the view its state and its events.
 */
export type EmitterClass<E> = { new (view: { readonly vsid: string }): E; readonly CLASS_ID: string }

/** The state of the scope an emitter sends for. */
export type StateOf<E> = E extends { readonly state: infer S } ? S : never
