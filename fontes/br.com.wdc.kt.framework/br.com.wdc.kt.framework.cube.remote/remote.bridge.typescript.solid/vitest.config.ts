import { defineConfig } from 'vitest/config'

// Solid's client build: under Node, `solid-js` resolves to its server build, which runs no effects.
const CLIENT = ['browser', 'development']

// The bridge runs in a browser: the tests run in Node, with the few browser globals the protocol's client reads, and
// Solid's reactive core with no DOM.
export default defineConfig({
  resolve: { conditions: CLIENT },
  ssr: { resolve: { conditions: CLIENT, externalConditions: CLIENT } },
  test: {
    environment: 'node',
    include: ['test/**/*.test.ts'],
    setupFiles: ['../remote.bridge.typescript/test/browserGlobals.ts'],
    testTimeout: 30000,
  },
})
