import fs from 'node:fs/promises'
import path from 'node:path'
import { assessExposure } from './dependency-exposure.mjs'

const [bomPath = 'target/bom.json', outputPath = 'target/osv-audit.json'] = process.argv.slice(2)
const bom = JSON.parse(await fs.readFile(bomPath, 'utf8'))
const components = (bom.components || []).filter(component => component.purl?.startsWith('pkg:maven/')
  && component.group !== 'com.eypasoft')
if (!components.length) throw new Error('SBOM contains no external Maven components')
const unresolved=components.filter(component => !component.hashes?.some(hash => ['SHA-256','SHA-512','SHA-1'].includes(hash.alg)))
if(unresolved.length) throw new Error(`SBOM contains ${unresolved.length} unhashed/unresolved components; build dependencies before auditing`)
const queries = components.map(component => ({ package: { purl: component.purl } }))
async function json(url, body) {
  const response = await fetch(url, { method: body ? 'POST' : 'GET',
    headers: body ? { 'Content-Type': 'application/json' } : undefined,
    body: body ? JSON.stringify(body) : undefined, signal: AbortSignal.timeout(45000) })
  if (!response.ok) throw new Error(`OSV request failed: HTTP ${response.status}`)
  return response.json()
}
const matches = []
for (let offset = 0; offset < queries.length; offset += 100) {
  const result = await json('https://api.osv.dev/v1/querybatch', { queries: queries.slice(offset, offset + 100) })
  if (!Array.isArray(result.results) || result.results.length !== queries.slice(offset, offset + 100).length) {
    throw new Error('OSV returned an incomplete batch; audit cannot be accepted')
  }
  result.results.forEach((item, index) => {
    if (item.vulns?.length) matches.push({ component: components[offset + index].purl, vulnerabilities: item.vulns })
  })
}
const ids = [...new Set(matches.flatMap(item => item.vulnerabilities.map(vulnerability => vulnerability.id)))]
const details = []
for (let offset = 0; offset < ids.length; offset += 4) {
  details.push(...await Promise.all(ids.slice(offset, offset + 4).map(id => json(`https://api.osv.dev/v1/vulns/${encodeURIComponent(id)}`))))
}
const { assessments } = JSON.parse(await fs.readFile('config/dependency-exposure.json', 'utf8'))
const exposure = await assessExposure(matches, assessments, suite => fs.readFile(
  `euframe-server/target/surefire-reports/TEST-${suite}.xml`, 'utf8'))
const report = { source: 'https://api.osv.dev', queriedAt: new Date().toISOString(),
  components: components.length, matches, details, ...exposure }
await fs.mkdir(path.dirname(outputPath), { recursive: true })
await fs.writeFile(outputPath, JSON.stringify(report, null, 2) + '\n')
console.log(`OSV checked ${components.length} Maven components: ${matches.length} affected components, ${ids.length} advisories`)
for (const match of matches) console.log(match.component, match.vulnerabilities.map(item => item.id).join(', '))
console.log(`${exposure.notAffected.length} verified not-affected assessments; ${exposure.blocking.length} blocking advisories`)
// Do not convert scanner errors or unknown severity into a successful gate.
if (exposure.blocking.length) process.exitCode = 1
