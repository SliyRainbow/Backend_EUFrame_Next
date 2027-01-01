import fs from 'node:fs'
import path from 'node:path'
import { createRequire } from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'

const backend = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const configuredFrontend = process.argv[2]?.trim() || process.env.FRONTEND_REPO_DIR?.trim()
const frontend = path.resolve(configuredFrontend || path.join(backend, '..', 'Frontend_EUFrame_Next'))
if (!fs.existsSync(frontend) || !fs.statSync(frontend).isDirectory()) {
  console.error(
    `Frontend repository directory not found: ${frontend}\n` +
    'Pass the frontend path as an argument, set FRONTEND_REPO_DIR, or check out Frontend_EUFrame_Next next to Backend_EUFrame_Next.'
  )
  process.exit(1)
}
const typescriptDir = path.join(frontend, 'node_modules', 'typescript')
if (!fs.existsSync(typescriptDir)) {
  console.error(
    `Missing TypeScript dependency in frontend repository: ${typescriptDir}\n` +
    'Install frontend dependencies (e.g. `npm ci` in the frontend repository) or set FRONTEND_REPO_DIR to a frontend checkout with installed dependencies.'
  )
  process.exit(1)
}
async function loadTypeScriptParser(frontendDir) {
  const frontendRequire = createRequire(path.join(frontendDir, 'package.json'))
  const legacyTs = frontendRequire('typescript')
  if (typeof legacyTs?.createSourceFile === 'function' && legacyTs.ScriptTarget) {
    return {
      SyntaxKind: legacyTs.SyntaxKind,
      isStringLiteralLike: legacyTs.isStringLiteralLike,
      isIdentifier: legacyTs.isIdentifier,
      isTemplateExpression: legacyTs.isTemplateExpression,
      isBinaryExpression: legacyTs.isBinaryExpression,
      isVariableDeclaration: legacyTs.isVariableDeclaration,
      isCallExpression: legacyTs.isCallExpression,
      isObjectLiteralExpression: legacyTs.isObjectLiteralExpression,
      isPropertyAssignment: legacyTs.isPropertyAssignment,
      isSpreadAssignment: legacyTs.isSpreadAssignment,
      forEachChild: legacyTs.forEachChild,
      withSourceFile(file, text, fn) {
        return fn(legacyTs.createSourceFile(file, text, legacyTs.ScriptTarget.Latest, true))
      },
      close() {}
    }
  }
  const [syncMod, astMod] = await Promise.all([
    import(pathToFileURL(frontendRequire.resolve('typescript/sync')).href),
    import(pathToFileURL(frontendRequire.resolve('typescript/ast')).href)
  ])
  const api = new syncMod.API({})
  return {
    SyntaxKind: astMod.SyntaxKind,
    isStringLiteralLike: astMod.isStringLiteralLikeNode ?? astMod.isStringLiteralLike,
    isIdentifier: astMod.isIdentifier,
    isTemplateExpression: astMod.isTemplateExpression,
    isBinaryExpression: astMod.isBinaryExpression,
    isVariableDeclaration: astMod.isVariableDeclaration,
    isCallExpression: astMod.isCallExpression,
    isObjectLiteralExpression: astMod.isObjectLiteralExpression,
    isPropertyAssignment: astMod.isPropertyAssignment,
    isSpreadAssignment: astMod.isSpreadAssignment,
    forEachChild: (node, cb) => node.forEachChild(cb),
    withSourceFile(file, text, fn) {
      const scriptKind = file.endsWith('.mjs') ? astMod.ScriptKind.JS : astMod.ScriptKind.TS
      const retained = api.createSourceFile(file, text, { scriptKind })
      try {
        return fn(retained.sourceFile)
      } finally {
        retained.dispose?.()
      }
    },
    close() {
      api.close()
    }
  }
}
let ts
try {
  ts = await loadTypeScriptParser(frontend)
} catch (error) {
  console.error(
    `Failed to load TypeScript from frontend repository (${frontend}): ${error?.message ?? error}\n` +
    'Install frontend dependencies (e.g. `npm ci` in the frontend repository) or set FRONTEND_REPO_DIR to a frontend checkout with installed dependencies.'
  )
  process.exit(1)
}
const contracts = path.join(backend, 'doc', 'api')
const rows = fs.readFileSync(path.join(contracts, 'operations.tsv'), 'utf8').trim().split(/\r?\n/).slice(1)
const operations = rows.map(row => {
  const [path, method, , , , , , body] = row.split('\t')
  return { path: path.replace(/\{[^}]+\}/g, '*'), method, body }
})
const paths = [...new Set(operations.map(operation => operation.path))]
const legacy = fs.readFileSync(path.join(contracts, 'retired-routes.tsv'), 'utf8').trim().split(/\r?\n/).slice(1)
  .map(row => row.split('\t')[0]).filter(value => !paths.includes(value.replace(/\{[^}]+\}/g, '*')))
const findings = []
let scanned = 0
let candidates = 0
let verifiedCalls = 0
function walk(directory) {
  return fs.readdirSync(directory, { withFileTypes: true }).flatMap(entry => {
    const file = path.join(directory, entry.name)
    return entry.isDirectory() ? walk(file) : /\.(ts|vue|mjs)$/.test(entry.name) ? [file] : []
  })
}
function compatible(actual, known) {
  const a = actual.split('/'), b = known.split('/')
  return a.length <= b.length && a.every((part, index) => part === '*' || b[index] === '*' || part === b[index])
}
try {
  for (const file of [...walk(path.join(frontend, 'app')), ...walk(path.join(frontend, 'server'))]) {
    const raw = fs.readFileSync(file, 'utf8')
    const text = file.endsWith('.vue') ? [...raw.matchAll(/<script\b[^>]*>([\s\S]*?)<\/script>/g)].map(m => m[1]).join('\n') : raw
    ts.withSourceFile(file, text, source => {
      const constants = new Map()
      function resolve(node) {
        if (ts.isStringLiteralLike(node)) return node.text
        if (ts.isIdentifier(node)) return constants.get(node.text)
        if (ts.isTemplateExpression(node)) return node.head.text + node.templateSpans.map(span => (resolve(span.expression) ?? '*') + span.literal.text).join('')
        if (ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.PlusToken) {
          const left = resolve(node.left), right = resolve(node.right)
          if (left !== undefined) return left + (right ?? '*')
        }
        return undefined
      }
      function collect(node) {
        if (ts.isVariableDeclaration(node) && ts.isIdentifier(node.name) && node.initializer) {
          const value = resolve(node.initializer)
          if (value !== undefined) constants.set(node.name.text, value)
        }
        ts.forEachChild(node, collect)
      }
      collect(source)
      function checkCall(node) {
        const client = node.expression.getText(source)
        if (!['fetcher', '$fetch', 'requestResource', 'requestNoContent'].includes(client)) return
        const target = node.arguments[0] && resolve(node.arguments[0])
        if (!target?.startsWith('/api/') || target.startsWith('/api/ws')) return
        const route = target.split('?')[0]
        let options = node.arguments[1]
        if (options && ts.isCallExpression(options) && options.expression.getText(source) === 'buildOptions') options = options.arguments[0]
        if (options && !ts.isObjectLiteralExpression(options)) return
        const property = options?.properties.find(p => p.name?.getText(source) === 'method')
        let method = 'GET'
        if (property) {
          if (!ts.isPropertyAssignment(property)) return
          method = resolve(property.initializer)
        } else if (options?.properties.some(p => ts.isSpreadAssignment(p))) {
          return
        }
        if (!method || method.includes('*')) return
        const matches = operations.filter(op => route.split('/').length === op.path.split('/').length && compatible(route, op.path))
        // Unresolved expressions can expand into several path segments.
        if (!matches.length && route.includes('*')) return
        const body = client === 'requestNoContent' ? 'empty' : client === 'requestResource' ? 'data' : undefined
        verifiedCalls++
        if (!matches.some(op => op.method === method && (!body || op.body === body))) {
          findings.push({ file: path.relative(frontend, file), line: source.getLineAndCharacterOfPosition(node.getStart(source)).line + 1,
            path: route, method, expectedBody: body })
        }
      }
      function inspect(node) {
        if (ts.isCallExpression(node)) checkCall(node)
        if (ts.isStringLiteralLike(node) || ts.isTemplateExpression(node) || ts.isBinaryExpression(node)) {
          const value = resolve(node)
          if (value?.startsWith('/api/')) {
            candidates++
            const route = value.split('?')[0].replace(/\/+$/, '')
            const retired = legacy.find(old => route === old.replace(/\{[^}]+\}/g, '*'))
            const supported = route === '/api/ws' || route.startsWith('/api/ws/') || paths.some(known => compatible(route, known))
            if (retired || !supported) findings.push({ file: path.relative(frontend, file), line: source.getLineAndCharacterOfPosition(node.pos).line + 1, path: route })
          }
        }
        ts.forEachChild(node, inspect)
      }
      inspect(source)
      scanned++
    })
  }
} finally {
  ts.close()
}
const unique = [...new Map(findings.map(value => [JSON.stringify(value), value])).values()]
console.log(JSON.stringify({ scanned, candidates, verifiedCalls, unmatched: unique }, null, 2))
process.exitCode = unique.length ? 1 : 0
