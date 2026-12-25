/** The protocol's client knows no UI technology: its entry and what it imports import no React. */
import { existsSync, readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { expect, test } from 'vitest'

const SRC = join(__dirname, '..', 'src')

/** The source file an import names, or `null` for a package's. */
function sourceOf(from: string, specifier: string) {
  if (!specifier.startsWith('.')) return null
  const base = resolve(dirname(from), specifier.replace(/\.js$/, ''))
  for (const candidate of [base, `${base}.ts`, `${base}.tsx`]) {
    if (existsSync(candidate) && candidate.match(/\.tsx?$/)) return candidate
  }
  throw new Error(`no source for ${specifier} in ${from}`)
}

test('the entry and what it imports import no React', () => {
  const seen = new Set<string>()
  const packages = new Set<string>()
  const visit = (file: string) => {
    if (seen.has(file)) return
    seen.add(file)
    const text = readFileSync(file, 'utf8')
    for (const [, from, bare] of text.matchAll(/\bfrom\s*["']([^"']+)["']|^\s*import\s*["']([^"']+)["']/gm)) {
      const specifier = from ?? bare
      const source = sourceOf(file, specifier)
      if (source) visit(source)
      else packages.add(specifier)
    }
  }
  visit(join(SRC, 'index.ts'))

  expect(seen.size).toBeGreaterThan(5)
  expect([...packages].filter((name) => name === 'react' || name.startsWith('react-') || name === 'history')).toEqual(
    [],
  )
  expect([...seen].every((file) => file.endsWith('.ts'))).toBe(true)
})
