/** A form field's writer keeps the view's state of the field: what the host writes back meets what was typed. */
import { afterEach, expect, test } from 'vitest'

import { ScopeCoordinator } from '../src/ScopeCoordinator'
import { ViewBinding } from '../src/ViewBinding'

const started: ScopeCoordinator[] = []

afterEach(() => {
  for (const app of started.splice(0)) {
    app.onStop()
    app.reconnectController.close()
  }
})

function coordinator() {
  const app = new ScopeCoordinator('~fs:')
  started.push(app)
  return app
}

function viewOf(app: ScopeCoordinator, vsid: string) {
  const view = new ViewBinding(vsid)
  app.viewMap.set(vsid, view)
  return view
}

test("a value written back that equals the view's state before the typing is still a change the view sees", () => {
  const app = coordinator()
  const vsid = 'aaaaaaaaaaaa:1'
  const view = viewOf(app, vsid)
  let draws = 0
  view.forceUpdate = () => draws++

  view.setScope({ '#': vsid, postalCode: '12345678' })
  app.setField(vsid, 'postalCode', '12345-6780')
  expect(view.getScope().postalCode).toBe('12345-6780')
  expect(draws).toBe(2)

  view.setScope({ '#': vsid, '~': true, postalCode: '12345678' })
  expect(view.getScope().postalCode).toBe('12345678')

  app.setField(vsid, 'postalCode', null)
  expect('postalCode' in view.getScope()).toBe(false)
})

test('the value goes in the form data too, for the next event, also of a view not on screen', () => {
  const app = coordinator()
  const vsid = 'aaaaaaaaaaaa:1'
  viewOf(app, vsid)

  app.setField(vsid, 'street', 'Main St')
  app.setField('bbbbbbbbbbbb:9', 'street', 'no view')

  expect(app.formMap[vsid]).toEqual({ street: 'Main St' })
  expect(app.formMap['bbbbbbbbbbbb:9']).toEqual({ street: 'no view' })
})

test('while the page is not connected, neither the form data nor the state keeps it', () => {
  const app = coordinator()
  const vsid = 'aaaaaaaaaaaa:1'
  const view = viewOf(app, vsid)
  app.contextExchanger.down = true

  app.setField(vsid, 'street', 'Main St')

  expect(app.formMap[vsid]).toBeUndefined()
  expect('street' in view.getScope()).toBe(false)
})
