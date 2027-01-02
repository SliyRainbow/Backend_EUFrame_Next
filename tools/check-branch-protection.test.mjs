import assert from 'node:assert/strict'
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import {
  DEFAULT_MANIFEST,
  DEFAULT_REPO,
  DEFAULT_RULESET_ID,
  DEFAULT_WORKFLOW,
  REQUIRED_GATE_CONTEXT,
  buildRemediationCommand,
  checkBranchProtection,
  compareLiveRuleset,
  fetchLiveRulesets,
  loadManifest,
  loadWorkflow,
  parseCliArgs,
  parseWorkflowJobs,
  validateBranchProtectionConfig,
  validateManifest,
  validateWorkflow
} from './check-branch-protection.mjs'

function clone(value) {
  return JSON.parse(JSON.stringify(value))
}

function makeLiveRuleset(overrides = {}) {
  const manifest = loadManifest(DEFAULT_MANIFEST)
  return {
    id: DEFAULT_RULESET_ID,
    node_id: 'RRS_test',
    source_type: 'Repository',
    source: DEFAULT_REPO,
    created_at: '2026-12-31T00:00:00Z',
    updated_at: '2027-01-01T13:58:39Z',
    ...clone(manifest),
    ...overrides
  }
}

test('validates the repository manifest and quality workflow', () => {
  const { ok, manifest, workflow } = validateBranchProtectionConfig({
    manifestPath: DEFAULT_MANIFEST,
    workflowPath: DEFAULT_WORKFLOW
  })

  assert.equal(ok, true)
  assert.equal(manifest.target, 'branch')
  assert.equal(manifest.enforcement, 'active')
  assert.deepEqual(manifest.conditions.ref_name.include, ['~DEFAULT_BRANCH'])
  assert.deepEqual(manifest.conditions.ref_name.exclude, [])

  const statusRule = manifest.rules.find(rule => rule.type === 'required_status_checks')
  assert.deepEqual(statusRule.parameters.required_status_checks, [
    { context: REQUIRED_GATE_CONTEXT, integration_id: 15368 }
  ])

  assert.equal(workflow.gateJob.id, 'build')
  assert.ok(workflow.gateJob.needs.includes('compile-and-audit'))
  assert.ok(workflow.gateJob.needs.includes('test'))
})

test('rejects a manifest missing the required build status check', () => {
  const invalid = clone(loadManifest(DEFAULT_MANIFEST))
  const statusRule = invalid.rules.find(rule => rule.type === 'required_status_checks')
  statusRule.parameters.required_status_checks = [
    { context: 'compile-and-audit', integration_id: 15368 }
  ]

  assert.throws(() => validateManifest(invalid), /must require "build"/)
})

test('rejects manifest requiring intermediate jobs or matrix shards directly', () => {
  for (const forbiddenContext of [
    'compile-and-audit',
    'test',
    'test (core-infra-light)',
    'test (content)',
    'test (server-app)'
  ]) {
    const invalid = clone(loadManifest(DEFAULT_MANIFEST))
    const statusRule = invalid.rules.find(rule => rule.type === 'required_status_checks')
    statusRule.parameters.required_status_checks.push({
      context: forbiddenContext,
      integration_id: 15368
    })

    const escaped = forbiddenContext.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
    assert.throws(
      () => validateManifest(invalid),
      new RegExp(`must not require "${escaped}" directly`)
    )
  }
})

test('rejects inactive enforcement, missing default branch target, or missing required rules', () => {
  const disabled = clone(loadManifest(DEFAULT_MANIFEST))
  disabled.enforcement = 'evaluate'
  assert.throws(() => validateManifest(disabled), /enforcement must be "active"/)

  const wrongBranch = clone(loadManifest(DEFAULT_MANIFEST))
  wrongBranch.conditions.ref_name.include = ['refs/heads/main']
  assert.throws(() => validateManifest(wrongBranch), /~DEFAULT_BRANCH/)

  for (const removedType of ['deletion', 'non_fast_forward', 'pull_request', 'required_status_checks']) {
    const missingRule = clone(loadManifest(DEFAULT_MANIFEST))
    missingRule.rules = missingRule.rules.filter(rule => rule.type !== removedType)
    assert.throws(() => validateManifest(missingRule), new RegExp(`missing required rule "${removedType}"`))
  }
})

test('parses workflow jobs with flow lists, block lists, and custom job names', () => {
  const blockListYaml = `
name: quality
jobs:
  compile-and-audit:
    runs-on: ubuntu-latest
  test:
    name: test (\${{ matrix.shard }})
    needs: [compile-and-audit]
    runs-on: ubuntu-latest
  final-gate:
    name: build
    needs:
      - compile-and-audit
      - test
    runs-on: ubuntu-latest
`
  const parsed = parseWorkflowJobs(blockListYaml)
  assert.deepEqual(parsed.get('final-gate'), {
    id: 'final-gate',
    name: 'build',
    needs: ['compile-and-audit', 'test']
  })
  assert.equal(validateWorkflow(blockListYaml).gateJob.id, 'final-gate')

  const flowListYaml = `
name: quality
jobs:
  compile-and-audit:
    runs-on: ubuntu-latest
  test:
    runs-on: ubuntu-latest
  build:
    needs: [compile-and-audit, test]
    runs-on: ubuntu-latest
`
  assert.equal(validateWorkflow(flowListYaml).gateJob.id, 'build')
})

test('rejects workflows missing build, renaming build, or omitting compile-and-audit or test in build.needs', () => {
  const missingBuild = `
name: quality
jobs:
  compile-and-audit:
    runs-on: ubuntu-latest
  test:
    needs: [compile-and-audit]
    runs-on: ubuntu-latest
`
  assert.throws(
    () => validateWorkflow(missingBuild),
    /missing job with effective status check context "build"/
  )

  const renamedBuild = `
name: quality
jobs:
  build:
    name: Wrong Gate Name
    needs: [compile-and-audit, test]
    runs-on: ubuntu-latest
`
  assert.throws(
    () => validateWorkflow(renamedBuild),
    /missing job with effective status check context "build"/
  )

  const missingCompile = `
name: quality
jobs:
  build:
    needs: [test]
    runs-on: ubuntu-latest
`
  assert.throws(
    () => validateWorkflow(missingCompile),
    /must depend on "compile-and-audit" via needs/
  )

  const missingTest = `
name: quality
jobs:
  build:
    needs:
      - compile-and-audit
    runs-on: ubuntu-latest
`
  assert.throws(
    () => validateWorkflow(missingTest),
    /must depend on "test" via needs/
  )
})

test('loads the repository workflow via loadWorkflow', () => {
  const workflow = loadWorkflow(DEFAULT_WORKFLOW)
  assert.equal(workflow.gateJob.id, 'build')
  assert.deepEqual(workflow.gateJob.needs, ['compile-and-audit', 'test'])
})

test('compareLiveRuleset passes when live ruleset matches manifest (including extra GitHub fields)', () => {
  const manifest = loadManifest(DEFAULT_MANIFEST)
  const live = makeLiveRuleset()
  const prRule = live.rules.find(rule => rule.type === 'pull_request')
  prRule.parameters.allowed_merge_methods = ['merge', 'squash', 'rebase']

  const result = compareLiveRuleset(manifest, [live])
  assert.equal(result.ok, true)
  assert.deepEqual(result.drifts, [])
  assert.equal(result.matchedRuleset.id, DEFAULT_RULESET_ID)

  // Also supports passing a single ruleset object directly
  const singleResult = compareLiveRuleset(manifest, live)
  assert.equal(singleResult.ok, true)
  assert.deepEqual(singleResult.drifts, [])
})

test('compareLiveRuleset detects status check drift on ruleset 31037257 and formats exact PUT remediation', () => {
  const manifest = loadManifest(DEFAULT_MANIFEST)
  const driftedLive = makeLiveRuleset()
  const statusRule = driftedLive.rules.find(rule => rule.type === 'required_status_checks')
  statusRule.parameters.required_status_checks = [
    { context: 'compile-and-audit', integration_id: 15368 },
    { context: 'test (server-app)', integration_id: 15368 }
  ]

  const result = compareLiveRuleset(manifest, [driftedLive])
  assert.equal(result.ok, false)
  assert.ok(result.drifts.includes('Missing required status check context "build"'))
  assert.ok(result.drifts.some(drift => drift.includes('Forbidden direct required status check "compile-and-audit"')))
  assert.ok(result.drifts.some(drift => drift.includes('Forbidden direct required status check "test (server-app)"')))

  const remediation = buildRemediationCommand({
    repo: DEFAULT_REPO,
    matchedRuleset: result.matchedRuleset,
    manifestPath: DEFAULT_MANIFEST
  })
  assert.equal(
    remediation,
    `gh api --method PUT /repos/SliyRainbow/Backend_EUFrame_Next/rulesets/${DEFAULT_RULESET_ID} --input .github/rulesets/main-protection.json`
  )
})

test('compareLiveRuleset detects empty rulesets list and formats POST remediation command', () => {
  const manifest = loadManifest(DEFAULT_MANIFEST)
  const result = compareLiveRuleset(manifest, [])
  assert.equal(result.ok, false)
  assert.equal(result.matchedRuleset, null)
  assert.match(result.drifts[0], /No branch ruleset found/)

  assert.equal(
    buildRemediationCommand({ repo: DEFAULT_REPO, matchedRuleset: null }),
    'gh api --method POST /repos/SliyRainbow/Backend_EUFrame_Next/rulesets --input .github/rulesets/main-protection.json'
  )
})

test('compareLiveRuleset detects name drift on ruleset 31037257, enforcement drift, wrong integration_id, and missing rules', () => {
  const manifest = loadManifest(DEFAULT_MANIFEST)

  const renamed = compareLiveRuleset(manifest, [makeLiveRuleset({ name: 'Renamed main protection' })])
  assert.equal(renamed.ok, false)
  assert.equal(renamed.matchedRuleset.id, DEFAULT_RULESET_ID)
  assert.ok(renamed.drifts.some(drift => /Ruleset name drift/.test(drift)))

  const disabled = compareLiveRuleset(manifest, [makeLiveRuleset({ enforcement: 'disabled' })])
  assert.equal(disabled.ok, false)
  assert.ok(disabled.drifts.some(drift => /enforcement drift/i.test(drift)))

  const wrongIntegration = makeLiveRuleset()
  const statusRule = wrongIntegration.rules.find(rule => rule.type === 'required_status_checks')
  statusRule.parameters.required_status_checks = [{ context: 'build', integration_id: null }]
  const integrationResult = compareLiveRuleset(manifest, [wrongIntegration])
  assert.equal(integrationResult.ok, false)
  assert.ok(integrationResult.drifts.some(drift => /integration_id drift/.test(drift)))

  const missingRuleLive = makeLiveRuleset()
  missingRuleLive.rules = missingRuleLive.rules.filter(rule => rule.type !== 'deletion')
  const missingRuleResult = compareLiveRuleset(manifest, [missingRuleLive])
  assert.equal(missingRuleResult.ok, false)
  assert.ok(missingRuleResult.drifts.some(drift => drift.includes('Missing required rule "deletion"')))
})

test('fetchLiveRulesets hydrates ruleset summaries via detail endpoint and sends optional token', async () => {
  const fullRuleset = makeLiveRuleset({ id: DEFAULT_RULESET_ID })
  const calls = []
  const fakeFetch = async (url, init) => {
    calls.push({ url, headers: init.headers })
    if (url.endsWith('/rulesets?includes_parents=false')) {
      return {
        ok: true,
        status: 200,
        json: async () => [
          { id: DEFAULT_RULESET_ID, name: fullRuleset.name, target: 'branch', enforcement: 'active' },
          { id: 999, name: 'Protect tags', target: 'tag', enforcement: 'active' }
        ]
      }
    }
    if (url.endsWith(`/rulesets/${DEFAULT_RULESET_ID}`)) {
      return {
        ok: true,
        status: 200,
        json: async () => fullRuleset
      }
    }
    return { ok: false, status: 404, json: async () => ({}) }
  }

  const rulesets = await fetchLiveRulesets({
    repo: DEFAULT_REPO,
    token: 'test-token',
    fetchImpl: fakeFetch
  })

  assert.equal(calls.length, 2)
  assert.equal(calls[0].headers.Authorization, 'Bearer test-token')
  assert.equal(
    calls[1].url,
    `https://api.github.com/repos/SliyRainbow/Backend_EUFrame_Next/rulesets/${DEFAULT_RULESET_ID}`
  )
  assert.equal(rulesets.length, 2)
  assert.equal(rulesets[0].rules.length, 4)
})

test('fetchLiveRulesets surfaces auth hint on 403 when unauthenticated and supports gh api fallback', async () => {
  const fakeFetch = async () => ({ ok: false, status: 403, json: async () => ({}) })
  await assert.rejects(
    () => fetchLiveRulesets({ repo: DEFAULT_REPO, token: '', fetchImpl: fakeFetch }),
    /HTTP 403.*GITHUB_TOKEN/
  )

  const fullRuleset = makeLiveRuleset({ id: DEFAULT_RULESET_ID })
  const fakeGh = (args) => {
    if (args[1] === `repos/${DEFAULT_REPO}/rulesets?includes_parents=false`) {
      return {
        status: 0,
        stdout: JSON.stringify([{ id: DEFAULT_RULESET_ID, name: fullRuleset.name, target: 'branch', enforcement: 'active' }]),
        stderr: ''
      }
    }
    if (args[1] === `repos/${DEFAULT_REPO}/rulesets/${DEFAULT_RULESET_ID}`) {
      return { status: 0, stdout: JSON.stringify(fullRuleset), stderr: '' }
    }
    return { status: 1, stdout: '', stderr: 'not found' }
  }

  const ghRulesets = await fetchLiveRulesets({
    repo: DEFAULT_REPO,
    token: '',
    fetchImpl: fakeFetch,
    execGh: fakeGh
  })
  assert.equal(ghRulesets.length, 1)
  assert.equal(ghRulesets[0].id, DEFAULT_RULESET_ID)
})

test('checkBranchProtection supports offline mode, --live-file snapshots, and CLI argument parsing', async () => {
  const localResult = await checkBranchProtection()
  assert.equal(localResult.ok, true)
  assert.equal(localResult.mode, 'local')

  const dir = mkdtempSync(join(tmpdir(), 'euframe-backend-branch-protection-'))
  try {
    const liveFile = join(dir, 'live.json')
    writeFileSync(liveFile, JSON.stringify([makeLiveRuleset()]), 'utf8')
    const liveOk = await checkBranchProtection({ liveFile })
    assert.equal(liveOk.ok, true)
    assert.equal(liveOk.mode, 'live')
    assert.equal(liveOk.remediationCommand, null)

    const drifted = makeLiveRuleset()
    const statusRule = drifted.rules.find(rule => rule.type === 'required_status_checks')
    statusRule.parameters.required_status_checks = [{ context: 'test', integration_id: 15368 }]
    writeFileSync(liveFile, JSON.stringify([drifted]), 'utf8')

    const liveDrift = await checkBranchProtection({ liveFile })
    assert.equal(liveDrift.ok, false)
    assert.ok(
      liveDrift.remediationCommand.includes(
        `PUT /repos/SliyRainbow/Backend_EUFrame_Next/rulesets/${DEFAULT_RULESET_ID}`
      )
    )
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }

  const parsed = parseCliArgs(['--live', '--repo', 'owner/repo', '--json'])
  assert.equal(parsed.live, true)
  assert.equal(parsed.repo, 'owner/repo')
  assert.equal(parsed.json, true)
  assert.throws(() => parseCliArgs(['--bogus']), /Unknown argument/)
  assert.throws(() => parseCliArgs(['--repo']), /Missing value for --repo/)
})
