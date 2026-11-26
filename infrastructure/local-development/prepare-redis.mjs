import { createHash } from 'node:crypto'
import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { dirname, isAbsolute, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const directory = dirname(fileURLToPath(import.meta.url))
const repository = resolve(directory, '../..')
const configured = process.env.EUFRAME_SERVICE_DATA_DIR
const dataDirectory = configured ? (isAbsolute(configured) ? configured : resolve(directory, configured)) : resolve(directory, '.local-services')
const username = process.env.EUFRAME_REDIS_USERNAME || 'euframe_app'
const password = process.env.EUFRAME_REDIS_PASSWORD
if (!/^[a-zA-Z0-9_-]+$/.test(username) || !password) throw new Error('Set a valid Redis username and a nonempty password')
const fragments = await Promise.all([
  'euframe-message/src/main/resources/redis/socket-presence-permissions.txt',
  'euframe-user/src/main/resources/redis/qq-oauth-permissions.txt',
  'euframe-content/src/main/resources/redis/media-download-permissions.txt'
].map(path => readFile(resolve(repository, path), 'utf8')))
const permissions = fragments.flatMap(text => text.split(/\r?\n/).map(line => line.trim()).filter(line => line && !line.startsWith('#')))
const grants = [
  '~euframe:cache:v1:* ~rate-limit:* ~jwt:blacklist:* ~jwt:user-cutoff:* ~video:room:* ~session:loc:*',
  '+@read +@write +@keyspace +@string +@set +@hash +@list +@sortedset',
  '+@scripting +@transaction +@connection -@dangerous +info',
  ...permissions
]
const redisDirectory = resolve(dataDirectory, 'redis')
await mkdir(redisDirectory, { recursive: true })
const digest = createHash('sha256').update(password).digest('hex')
await writeFile(resolve(redisDirectory, 'users.acl'),
  `user default off\nuser ${username} on #${digest} resetchannels ${grants.join(' ')}\n`, { flag: 'wx', mode: 0o600 })
process.stdout.write('Created Redis ACL for local development. Existing ACL files are never overwritten.\n')
