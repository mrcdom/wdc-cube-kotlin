import { expect, test, type Page } from '@playwright/test'
import { answerDialog, signIn, USER } from './support'

/**
 * An unexpected error on the host reaches the remote views as the root's toast: a message of the catalog the browser
 * shows in its own language, over the screen, one per error — the host counts them (`errorSeq`), and the same message
 * twice is two toasts.
 *
 * Nothing a client sends makes the host fail any more — what it gets wrong is discarded with a line in the host's
 * log —, so the test sits between the page and the host on the WebSocket and plays the host for the error: it sends
 * the page the root's scope the host last sent, with the message and the count the host writes for an unexpected
 * error (`UnexpectedErrorToastTest`, on the host's side, checks those).
 */
const ROOT_VID = 'f2d345c4a610'

type Scope = Record<string, unknown> & { '#': string }

async function withHostLine(page: Page): Promise<{ error: (cause: string) => void; garbage: () => void }> {
  let toPage: ((message: string) => void) | null = null
  let toHost: ((message: string) => void) | null = null
  let root: Scope | null = null
  let requestId = 0
  let errors = 0

  await page.routeWebSocket(/\/dispatcher\//, (ws) => {
    const server = ws.connectToServer()
    toPage = (message) => ws.send(message)
    toHost = (message) => server.send(message)
    ws.onMessage((message) => server.send(message))
    server.onMessage((message) => {
      if (typeof message === 'string') {
        const answer = JSON.parse(message) as { requestId?: number; scopes?: Scope[] }
        if (typeof answer.requestId === 'number') requestId = answer.requestId
        const scope = answer.scopes?.find((it) => it['#'].startsWith(`${ROOT_VID}:`))
        if (scope) root = scope
      }
      ws.send(message)
    })
  })

  return {
    error: (cause) => {
      if (!toPage || !root) throw new Error('the host has not sent the root view yet')
      errors += 1
      const errorMessage = { key: 'error.unexpectedWithCause', args: { cause } }
      toPage(JSON.stringify({ requestId, scopes: [{ ...root, errorMessage, errorSeq: errors }] }))
    },
    garbage: () => {
      if (!toHost) throw new Error('the page opened no socket to the host')
      toHost('this is not JSON')
      toHost('{"requestId":1e20,"event":["7b32e816a191:0:2"]}')
    },
  }
}

const CLIENTS = [
  { name: 'TypeScript client', path: '/remote.react.typescript/index.html' },
  { name: 'Kotlin client', path: '/remote.react.kotlin/index.html' },
]

for (const client of CLIENTS) {
  test.describe(client.name, () => {
    test('in en-US, an unexpected error is a toast in English, over the screen', async ({ page }) => {
      const host = await withHostLine(page)
      await page.goto(client.path)
      await signIn(page)

      host.error('the database is away')
      await expect(page.getByText('An unexpected error occurred: the database is away')).toBeVisible({
        timeout: 10_000,
      })
      // the screen stays as it was
      await expect(page.getByText(USER.greeting)).toBeVisible()
    })

    test('the same error twice is two toasts', async ({ page }) => {
      const host = await withHostLine(page)
      await page.goto(client.path)
      await signIn(page)

      host.error('the database is away')
      const toast = page.getByText('An unexpected error occurred: the database is away')
      await expect(toast).toBeVisible({ timeout: 10_000 })
      await page.getByRole('button', { name: /close/i }).click()
      await expect(toast).toBeHidden()

      host.error('the database is away')
      await expect(toast).toBeVisible({ timeout: 10_000 })
    })

    test('what a client gets wrong raises no alert, and the session goes on', async ({ page }) => {
      const host = await withHostLine(page)
      await page.goto(client.path)
      await signIn(page)

      // not a message of the protocol, and an id past every client's integers: discarded by the host
      host.garbage()
      await page.waitForTimeout(500)
      await expect(page.getByText('Warning!')).toBeHidden()
      await expect(page.getByText(/An unexpected error occurred/)).toBeHidden()
      // and the page still talks to its session
      await page.getByRole('button', { name: 'Sign out' }).first().click()
      await answerDialog(page, 'Yes', 'Sign out? Your cart will be emptied.')
      await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible({ timeout: 10_000 })
    })

    test.describe('in pt-BR', () => {
      test.use({ locale: 'pt-BR' })

      test('an unexpected error is a toast in Portuguese', async ({ page }) => {
        const host = await withHostLine(page)
        await page.goto(client.path)
        await signIn(page, { signIn: 'Entrar', greeting: USER.greeting.replace('Hello', 'Olá') })

        host.error('the database is away')
        await expect(page.getByText('Ocorreu um erro inesperado: the database is away')).toBeVisible({
          timeout: 10_000,
        })
      })
    })
  })
}
