import { expect, test, type BrowserContext } from '@playwright/test'
import { signIn, watchErrors } from './support'

/**
 * Two tabs of the same browser that load at the same instant: each asks the host for a session id of its own, so
 * neither takes the other's session over, and each signs in on its own.
 */
async function twoTabsAtOnce(context: BrowserContext, path: string) {
  const first = await context.newPage()
  const second = await context.newPage()
  const errors = [watchErrors(first), watchErrors(second)]

  await Promise.all([first.goto(path), second.goto(path)])
  await Promise.all([signIn(first), signIn(second)])

  const ids = await Promise.all([first, second].map((page) => page.evaluate(() => sessionStorage.getItem('app_id'))))
  expect(ids[0], 'the first tab has an id').toBeTruthy()
  expect(ids[1], 'the second tab has an id').toBeTruthy()
  expect(ids[0]).not.toBe(ids[1])
  for (const page of [first, second]) {
    await expect(page.getByText('opened in another tab')).toHaveCount(0)
  }
  expect(errors.flat()).toEqual([])
}

test('remote view, TypeScript client: two tabs that load at once get a session each', async ({ context }) => {
  await twoTabsAtOnce(context, '/remote.react.typescript/index.html')
})

test('remote view, Kotlin client: two tabs that load at once get a session each', async ({ context }) => {
  await twoTabsAtOnce(context, '/remote.react.kotlin/index.html')
})
