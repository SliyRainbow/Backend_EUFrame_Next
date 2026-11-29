import assert from 'node:assert/strict'
import { test } from 'node:test'
import { assessExposure, loadAssessments, verifyEvidence } from './dependency-exposure.mjs'

const suite = 'example.ExposureTest'
const evidence = { suite, test: 'doesNotRenderViews' }
const xml = `<testsuite name="${suite}" tests="1" failures="0" errors="0" skipped="0">
  <testcase name="doesNotRenderViews(ApplicationContext)" classname="${suite}" />
</testsuite>`
const assessment = {
  component: 'pkg:maven/example/mvc@1.0?type=jar', id: 'GHSA-example', status: 'not_affected',
  reviewedAt: '2026-11-05', reviewBy: '2027-02-03', reason: 'The vulnerable feature is absent.',
  reference: 'https://example.org/advisory', evidence: [evidence]
}
const match = { component: assessment.component, vulnerabilities: [{ id: assessment.id }] }
const now = new Date('2026-11-05T12:00:00Z')

test('the checked-in assessment registry can be loaded and contains unique component/advisory pairs', async () => {
  const assessments = await loadAssessments()
  const pairs = assessments.map(({ component, id }) => JSON.stringify([component, id]))
  assert.equal(new Set(pairs).size, pairs.length)
})

test('only an exact component and advisory pair with executed evidence is assessed', async () => {
  const result = await assessExposure([match], [assessment], async () => xml, now)
  assert.equal(result.notAffected.length, 1)
  assert.deepEqual(result.blocking, [])
  for (const changed of [
    { ...match, component: 'pkg:maven/example/mvc@1.1?type=jar' },
    { ...match, vulnerabilities: [{ id: 'GHSA-new-advisory' }] }
  ]) {
    const unreviewed = await assessExposure([changed], [assessment], async () => xml, now)
    assert.equal(unreviewed.blocking.length, 1)
    assert.deepEqual(unreviewed.notAffected, [])
  }
})

test('failed, skipped, empty and unrelated reports cannot justify an assessment', () => {
  for (const invalid of [
    '', xml.replace('tests="1"', 'tests="0"'), xml.replace('failures="0"', 'failures="1"'),
    xml.replace('errors="0"', 'errors="1"'), xml.replace('skipped="0"', 'skipped="1"'),
    xml.replace('/>', '><skipped /></testcase>'), xml.replace('doesNotRenderViews(', 'differentTest('),
    xml.replace(`name="${suite}"`, 'name="other.Suite"')
  ]) assert.throws(() => verifyEvidence(invalid, evidence), /Missing successful test evidence/)
})

test('expired, malformed, duplicate or unbounded assessments fail closed', async () => {
  for (const invalid of [
    { ...assessment, reviewBy: '2026-11-04' }, { ...assessment, reviewBy: 'invalid' },
    { ...assessment, reviewBy: '2030-01-01' }, { ...assessment, reviewedAt: '2026-11-06' },
    { ...assessment, status: 'accepted_risk' }, { ...assessment, evidence: [] },
    { ...assessment, evidence: [{ ...evidence, suite: '../report' }] }
  ]) await assert.rejects(assessExposure([match], [invalid], async () => xml, now))
  await assert.rejects(assessExposure([match], [assessment, assessment], async () => xml, now), /Duplicate/)
  await assert.rejects(assessExposure([match], [assessment], async () => { throw new Error('report missing') }, now))
})
