// prepack of the TypeScript bridge: the canonical conformance fixtures go into the package, under conformance/, so
// that another implementation of the protocol (the Java framework) checks its copy against the ones published.
import { cpSync, rmSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

rmSync('conformance', { recursive: true, force: true })
cpSync(fileURLToPath(new URL('../conformance', import.meta.url)), 'conformance', { recursive: true })
