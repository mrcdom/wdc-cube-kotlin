import path from 'node:path'
import { defineConfig } from 'vite'

const here = import.meta.dirname
const bridges = path.resolve(here, '../../../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote')

// The client takes the bridge from its sources, so a change to the bridge shows at once; their own dependencies (the
// protocol's @noble/*) resolve from their folders, and React from this client's, one copy in the bundle. The bundle
// goes into the work directory's deployment/remote.react.typescript, a context the backend serves at
// /remote.react.typescript/; public/ (the context's description, context.html, for the landing page) goes with it.
export default defineConfig({
  root: 'src',
  base: './',
  publicDir: path.resolve(here, 'public'),
  resolve: {
    alias: [
      { find: /^@root\/(.*)$/, replacement: path.resolve(here, 'src/scripts') + '/$1' },
      { find: /^wdc-cube-kotlin-remote-bridge$/, replacement: `${bridges}/remote.bridge.typescript/src/index.ts` },
      {
        find: /^wdc-cube-kotlin-remote-bridge-react$/,
        replacement: `${bridges}/remote.bridge.typescript.react/src/index.tsx`,
      },
    ],
    dedupe: ['react', 'react-dom'],
  },
  build: {
    outDir: path.resolve(here, '../../../../work/deployment/remote.react.typescript'),
    emptyOutDir: true,
    sourcemap: true,
    // one bundle: the client is the whole application, its views registered at start; each language's texts but the
    // default's come in a chunk of their own, loaded before the page draws
    chunkSizeWarningLimit: 1024,
    rolldownOptions: {
      onwarn(warning, warn) {
        // MUI marks its modules 'use client', which only React Server Components read; this page runs in the browser
        if (warning.code === 'MODULE_LEVEL_DIRECTIVE') return
        warn(warning)
      },
    },
  },
})
