import { readFile } from 'node:fs/promises'

/** Load the repository's assessments before contacting the vulnerability service. */
export async function loadAssessments() {
  const file = new URL('../config/dependency-exposure.json', import.meta.url)
  const registry = JSON.parse(await readFile(file, 'utf8'))
  if (!Array.isArray(registry?.assessments)) {
    throw new Error('Expected an assessments array in config/dependency-exposure.json')
  }
  return registry.assessments
}

/** Exact, expiring applicability assessments; missing or failed evidence never passes the gate. */
export function verifyEvidence(xml, { suite, test }) {
  const header = xml.match(/<testsuite\b([^>]+)>/)?.[1] || ''
  const attribute = name => header.match(new RegExp(`\\b${name}="([^"]*)"`))?.[1]
  const executed = [...xml.matchAll(/<testcase\b[^>]*\bname="([^"]+)"/g)]
    .some(match => match[1].split('(')[0] === test)
  if (attribute('name') !== suite || !(Number(attribute('tests')) > 0)
    || ['failures', 'errors', 'skipped'].some(name => attribute(name) !== '0')
    || /<(?:failure|error|skipped)\b/.test(xml) || !executed) {
    throw new Error(`Missing successful test evidence: ${suite}#${test}`)
  }
}

export async function assessExposure(matches, assessments, readEvidence, now = new Date()) {
  const notAffected = []
  const blocking = []
  for (const match of matches) {
    for (const vulnerability of match.vulnerabilities) {
      const candidates = assessments.filter(item => item.component === match.component && item.id === vulnerability.id)
      if (!candidates.length) {
        blocking.push({ component: match.component, id: vulnerability.id })
        continue
      }
      if (candidates.length !== 1) throw new Error(`Duplicate assessment: ${vulnerability.id}`)
      const assessment = candidates[0]
      const reviewedAt = Date.parse(assessment.reviewedAt)
      const reviewBy = Date.parse(`${assessment.reviewBy}T23:59:59Z`)
      if (assessment.status !== 'not_affected' || !assessment.reason?.trim()
        || !Number.isFinite(reviewedAt) || !Number.isFinite(reviewBy)
        || reviewedAt > now.getTime() || reviewBy < now.getTime()
        || reviewBy - reviewedAt > 91 * 86_400_000
        || !assessment.reference?.startsWith('https://') || !assessment.evidence?.length) {
        throw new Error(`Invalid or expired applicability assessment: ${vulnerability.id}`)
      }
      for (const evidence of assessment.evidence) {
        if (!/^[A-Za-z0-9_.]+$/.test(evidence.suite) || !/^[A-Za-z0-9_]+$/.test(evidence.test)) {
          throw new Error(`Invalid evidence identifier: ${vulnerability.id}`)
        }
        verifyEvidence(await readEvidence(evidence.suite), evidence)
      }
      notAffected.push(assessment)
    }
  }
  return { notAffected, blocking }
}
