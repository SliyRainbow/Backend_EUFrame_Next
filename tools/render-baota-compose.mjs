import { readFileSync } from 'node:fs'
import { parseEnv } from 'node:util'

const project = process.argv[2]
if (!['postgresql', 'redis', 'rabbitmq'].includes(project)) {
  throw new Error('Usage: node tools/render-baota-compose.mjs <postgresql|redis|rabbitmq>')
}
const infrastructure = new URL('../infrastructure/', import.meta.url)
const baseline = parseEnv(readFileSync(new URL('middleware-images.properties', infrastructure), 'utf8'))
const template = readFileSync(new URL(`production/baota/${project}/docker-compose.yaml`, infrastructure), 'utf8')
const imageField = /^( +image: )\$\{(EUFRAME_[A-Z]+_IMAGE):\?[^}]*\}(?=\r?$)/m
const match = template.match(imageField)
const image = match && baseline[match[2]]
if (!image || !/^[\w./-]+:[\w.-]+@sha256:[a-f0-9]{64}$/.test(image)) {
  throw new Error(`Missing pinned image for ${project}`)
}
// Only materialize the image. The panel supplies its own credentials and host settings at startup.
process.stdout.write(template.replace(imageField, (_, prefix) => prefix + image))
