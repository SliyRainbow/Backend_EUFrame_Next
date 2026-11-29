import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { parseEnv } from 'node:util'
import { test } from 'node:test'

const infrastructure = new URL('../infrastructure/', import.meta.url)
const baselineFile = fileURLToPath(new URL('middleware-images.properties', infrastructure))
const baseline = parseEnv(readFileSync(baselineFile, 'utf8'))
const credentials = {
  EUFRAME_DB_USERNAME: 'fixture', EUFRAME_DB_PASSWORD: 'fixture',
  EUFRAME_REDIS_PASSWORD: 'fixture', EUFRAME_RABBITMQ_USERNAME: 'fixture', EUFRAME_RABBITMQ_PASSWORD: 'fixture',
  POSTGRES_USER: 'fixture', POSTGRES_PASSWORD: 'fixture', REDIS_PASSWORD: 'fixture',
  RABBITMQ_DEFAULT_USER: 'fixture', RABBITMQ_DEFAULT_PASS: 'fixture', LAN_ADDRESS: '127.0.0.1'
}
const env = { ...process.env, ...credentials }
for (const key of Object.keys(baseline)) delete env[key]

const services = {
  postgres: 'EUFRAME_POSTGRES_IMAGE', redis: 'EUFRAME_REDIS_IMAGE', rabbitmq: 'EUFRAME_RABBITMQ_IMAGE'
}
const manifests = [
  ['local-development/compose.yml', services],
  ...Object.entries({ postgresql: services.postgres, redis: services.redis, rabbitmq: services.rabbitmq })
    .map(([service, key]) => [`production/baota/${service}/docker-compose.yaml`, { [service]: key }])
]

for (const [file, expected] of manifests) {
  test(`${file} resolves the shared digests and reuses local images`, () => {
    const manifest = fileURLToPath(new URL(file, infrastructure))
    const config = JSON.parse(execFileSync('docker', [
      'compose', '--env-file', baselineFile, '-f', manifest, 'config', '--format', 'json'
    ], { encoding: 'utf8', env }))
    for (const [service, key] of Object.entries(expected)) {
      assert.match(baseline[key], /:[^@]+@sha256:[a-f0-9]{64}$/)
      assert.equal(config.services[service].image, baseline[key])
      assert.equal(config.services[service].pull_policy, 'missing')
      if (file.startsWith('production/baota/')) {
        const renderer = fileURLToPath(new URL('./render-baota-compose.mjs', import.meta.url))
        const rendered = execFileSync(process.execPath, [renderer, service], { encoding: 'utf8', env })
        const original = readFileSync(manifest, 'utf8')
        const withoutImage = text => text.split('\n').filter(line => !/^ +image: /.test(line))
        assert.deepEqual(withoutImage(rendered), withoutImage(original))
        assert.ok(rendered.includes(`image: ${baseline[key]}`))
      }
    }
  })
}
