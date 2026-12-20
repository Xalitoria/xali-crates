#!/usr/bin/env node
// Shared static-site builder and verifier for Xali web editors (synced from web/editor/scripts/cache-bust.mjs).
// Copies editor/web to an output directory, rewrites relative JS/CSS/HTML/schema references with `?v=<ver>`,
// asserts every replacement matched, checks import targets and required assets, and validates ESM syntax.

import fs from 'node:fs'
import path from 'node:path'
import { execFileSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const REQUIRED_ASSETS = ['schema.json', 'style.css', 'index.html', 'src/shared/core.css', 'src/boot.js']

/** Rewrites relative JS module imports, `new URL(..., import.meta.url)`, and `./schema.json` with `?v=<ver>`. */
export function rewriteJsSource(source, ver) {
  return source
    .replace(/(from\s+["'])(\.\.?\/[^"'?#]+\.js)(["'])/g, `$1$2?v=${ver}$3`)
    .replace(/(^\s*import\s+["'])(\.\.?\/[^"'?#]+\.js)(["'])/gm, `$1$2?v=${ver}$3`)
    .replace(/(import\s*\(\s*["'])(\.\.?\/[^"'?#]+\.js)(["']\s*\))/g, `$1$2?v=${ver}$3`)
    .replace(/(new\s+URL\s*\(\s*["'])(\.\.?\/[^"'?#]+\.js)(["']\s*,\s*import\.meta\.url\s*\))/g, `$1$2?v=${ver}$3`)
    .replace(/(["'])(\.\/schema\.json)(["'])/g, `$1$2?v=${ver}$3`)
}

/** Rewrites relative `@import` targets in CSS with `?v=<ver>` and checks that targets exist. */
export function rewriteCssSource(source, ver, cssFilePath = null) {
  let count = 0
  const rewritten = source.replace(
    /(@import\s+(?:url\(\s*)?["'])(\.\.?\/[^"'?#]+\.css)(["'](?:\s*\))?)/g,
    (_m, pre, rel, post) => {
      if (cssFilePath) {
        const target = path.resolve(path.dirname(cssFilePath), rel)
        if (!fs.existsSync(target)) throw new Error(`Missing CSS @import target ${rel} from ${cssFilePath}`)
      }
      count++
      return `${pre}${rel}?v=${ver}${post}`
    },
  )
  return { text: rewritten, count }
}

/** Replaces a literal substring in [source] and throws if it matched zero times. */
function replaceRequired(source, needle, replacement, label) {
  if (!source.includes(needle)) throw new Error(`Expected ${label} (${needle}) to match at least once`)
  return source.replaceAll(needle, replacement)
}

const isSubpath = (parent, child) => {
  const rel = path.relative(parent, child)
  return Boolean(rel && rel !== '..' && !rel.startsWith(`..${path.sep}`) && !path.isAbsolute(rel))
}

const resolveReal = (target) => {
  try {
    return fs.realpathSync(target)
  } catch {
    const parent = path.dirname(target)
    return parent === target ? path.resolve(target) : path.join(resolveReal(parent), path.basename(target))
  }
}

/**
 * Copies [srcDir] into [outDir] (stripping `test` and `_test`), applies cache-busting rewrites with [ver],
 * and verifies import targets, required assets, HTML/CSS rewrites, and ESM syntax.
 */
export function buildCacheBustedSite({ srcDir, outDir, ver, verify = true }) {
  if (!ver || !/^[A-Za-z0-9._-]+$/.test(ver)) {
    throw new Error(`Invalid cache-busting version string: ${JSON.stringify(ver)}`)
  }
  const absSrc = path.resolve(srcDir)
  const absOut = path.resolve(outDir)
  if (!fs.existsSync(absSrc) || !fs.statSync(absSrc).isDirectory()) {
    throw new Error(`Source directory does not exist: ${absSrc}`)
  }
  const realSrc = resolveReal(absSrc)
  const realOut = resolveReal(absOut)
  if (
    realOut === path.parse(realOut).root
    || realOut === realSrc
    || isSubpath(realOut, realSrc)
    || isSubpath(realSrc, realOut)
  ) {
    throw new Error(`Refusing unsafe output directory ${absOut} relative to source ${absSrc}`)
  }
  fs.rmSync(absOut, { recursive: true, force: true })
  fs.mkdirSync(absOut, { recursive: true })
  fs.cpSync(absSrc, absOut, { recursive: true })
  fs.rmSync(path.join(absOut, 'test'), { recursive: true, force: true })
  fs.rmSync(path.join(absOut, '_test'), { recursive: true, force: true })

  let jsCount = 0
  const walk = (dir) => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name)
      if (entry.isDirectory()) {
        walk(full)
      } else if (entry.name.endsWith('.js')) {
        const s = rewriteJsSource(fs.readFileSync(full, 'utf8'), ver)
        fs.writeFileSync(full, s)
        if (verify) {
          if (/(?:from\s+|import\s*\(\s*|^\s*import\s+|new\s+URL\s*\(\s*)["']\.\.?\/[^"'?#]+\.js["']/m.test(s)) {
            throw new Error(`Unversioned relative JS import left in ${full}`)
          }
          for (const m of s.matchAll(/(?:from\s+|import\s*\(\s*|^\s*import\s+|new\s+URL\s*\(\s*)["'](\.\.?\/[^"'?#]+\.js)\?v=/gm)) {
            const target = path.resolve(path.dirname(full), m[1])
            if (!fs.existsSync(target)) throw new Error(`Missing import target ${m[1]} from ${full}`)
          }
          execFileSync(process.execPath, ['--input-type=module', '--check'], { input: s })
        }
        jsCount++
      }
    }
  }
  walk(path.join(absOut, 'src'))

  const cssPath = path.join(absOut, 'style.css')
  const cssRes = rewriteCssSource(fs.readFileSync(cssPath, 'utf8'), ver, verify ? cssPath : null)
  if (cssRes.count < 1) throw new Error(`Expected at least one relative CSS @import rewrite in ${cssPath}`)
  fs.writeFileSync(cssPath, cssRes.text)

  const htmlPath = path.join(absOut, 'index.html')
  let html = fs.readFileSync(htmlPath, 'utf8')
  html = replaceRequired(html, 'href="style.css"', `href="style.css?v=${ver}"`, `${htmlPath} stylesheet link`)
  html = replaceRequired(html, 'src="./src/boot.js"', `src="./src/boot.js?v=${ver}"`, `${htmlPath} boot script`)
  fs.writeFileSync(htmlPath, html)

  if (verify) {
    for (const req of REQUIRED_ASSETS) {
      if (!fs.existsSync(path.join(absOut, req))) throw new Error(`Missing required asset ${req}`)
    }
  }

  return { jsCount, cssImports: cssRes.count, outDir: absOut }
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const [srcDir, outDir, ver] = process.argv.slice(2)
  if (!srcDir || !outDir || !ver) {
    console.error('Usage: node cache-bust.mjs <srcDir> <outDir> <version>')
    process.exit(2)
  }
  const res = buildCacheBustedSite({ srcDir, outDir, ver, verify: true })
  console.log(`Cache-busted and verified ${res.jsCount} JS modules (${res.cssImports} CSS @import) in ${res.outDir} (v=${ver})`)
}
