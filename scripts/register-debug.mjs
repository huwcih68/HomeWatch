// Local development only. Never pass a debug token through arguments, files or stdout.
import { execFileSync, spawn } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, readFileSync, createReadStream, appendFileSync, mkdirSync } from 'node:fs'
import { createRequire } from 'node:module'
import { join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { setTimeout as sleep } from 'node:timers/promises'

const script = fileURLToPath(import.meta.url)
const started = Date.now()
const root = fileURLToPath(new URL('../', import.meta.url))
const pkg = 'vn.edu.course.follow'
const mode = process.argv[2] ?? '--once'
const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT ||
  join(process.env.LOCALAPPDATA || '', 'Android', 'Sdk')
const adb = process.argv[3] || join(sdk, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb')
const log = join(root, 'build', 'debug-registration.log')
const sha = value => createHash('sha256').update(value).digest('hex')
const json = path => JSON.parse(readFileSync(path, 'utf8').replace(/^\uFEFF/, ''))
function report(message) {
  if (mode !== '--watch') console.log(message)
  mkdirSync(join(root, 'build'), { recursive: true })
  appendFileSync(log, new Date().toISOString() + ' ' + message + '\n')
}
function run(...args) {
  return execFileSync(adb, args, { encoding: 'utf8', windowsHide: true, timeout: 8000,
    stdio: ['ignore', 'pipe', 'pipe'], maxBuffer: 1024 * 1024 }).trim()
}
function devices() {
  return run('devices').split(/\r?\n/).flatMap(line => {
    const serial = /^(\S+)\s+device$/.exec(line)?.[1]
    // Only local emulators and USB. Do not connect to or scan other hosts.
    return serial && /^(?:127\.0\.0\.1:\d+|[\w-]+)$/.test(serial) ? [serial] : []
  })
}
async function apkDigest(path) {
  const hash = createHash('sha256')
  for await (const chunk of createReadStream(path)) hash.update(chunk)
  return hash.digest('hex')
}
function candidate(serial, id, digests) {
  const device = (...args) => run('-s', serial, ...args)
  const shell = (...args) => device('shell', ...args)
  const pid = shell('pidof', pkg)
  if (!/^\d+$/.test(pid)) return
  // Other connected devices may still be running an older IDE session.
  if (mode === '--watch') {
    const age = shell('ps', '-p', pid, '-o', 'ELAPSED').split(/\s+/).at(-1)
    if (!/^\d+:\d\d$/.test(age)) return
    const [minutes, seconds] = age.split(':').map(Number)
    if (minutes * 60 + seconds > (Date.now() - started) / 1000 + 3) return
  }
  const focus = shell('dumpsys', 'window').split('\n').find(s => s.includes('mCurrentFocus='))
  if (!focus?.includes(' ' + pkg + '/')) return
  const apk = /^package:(\/data\/app\/[a-zA-Z0-9_.=/~+-]+\/base\.apk)$/.exec(shell('pm', 'path', pkg))?.[1]
  if (!apk || !digests.has(shell('sha256sum', apk).split(/\s/)[0])) return
  if (!shell('dumpsys', 'package', pkg).match(/flags=\[[^\]]*\bDEBUGGABLE\b/i)) return
  const lines = device('logcat', '-d', '--pid=' + pid, '-v', 'tag', '-s',
    'com.google.firebase.appcheck.debug.internal.DebugAppCheckProvider:D', '*:S')
  if (!lines.includes(id) || shell('pidof', pkg) !== pid) return
  const tokens = new Set([...lines.matchAll(/Firebase App Check debug token:\s*([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\b/ig)].map(m => m[1]))
  if (tokens.size === 1) return [...tokens][0]
}
async function post(url, headers, body) {
  const res = await fetch(url, { method: 'POST', redirect: 'error', signal: AbortSignal.timeout(12000),
    headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify(body) })
  return { status: res.status, data: await res.json() }
}
async function register(config, client, token) {
  const id = client.client_info.mobilesdk_app_id
  const base = 'https://firebaseappcheck.googleapis.com/v1/projects/' +
    encodeURIComponent(config.project_info.project_number) + '/apps/' + encodeURIComponent(id)
  const check = () => post(base + ':exchangeDebugToken', {
    'X-Goog-Api-Key': client.api_key[0].current_key, 'X-Android-Package': pkg
  }, { debugToken: token })
  const before = await check()
  if (before.status === 200 && before.data.token) return report('App Check: already registered.')
  if (before.status !== 403 || !/attestation failed/i.test(before.data.error?.message ?? '')) {
    throw new Error('Unable to verify debug registration')
  }
  const { cert } = createRequire(join(root, 'backend', 'package.json'))('firebase-admin/app')
  const key = json(process.env.GOOGLE_APPLICATION_CREDENTIALS || join(root, 'secrets', 'firebase.json'))
  if (key.type !== 'service_account' || key.project_id !== config.project_info.project_id ||
      key.token_uri !== 'https://oauth2.googleapis.com/token' ||
      (key.universe_domain && key.universe_domain !== 'googleapis.com')) throw new Error('Wrong project')
  const auth = await cert(key).getAccessToken()
  const result = await post(base + '/debugTokens', { Authorization: 'Bearer ' + auth.access_token },
    { displayName: 'HomeWatch IDE ' + sha(token).slice(0, 10), token })
  if (![200, 201, 409].includes(result.status)) throw new Error('Registration failed')
  await sleep(2500)
  if (!(await check()).data.token) throw new Error('Registration not confirmed')
  report('App Check: registered and verified. Reopen Follow if Firebase throttled an earlier request.')
}
async function main() {
  if (mode === '--launch') {
    const worker = spawn(process.execPath, [script, '--watch', adb], {
      cwd: root, detached: true, windowsHide: true, stdio: 'ignore'
    })
    worker.unref()
    return
  }
  if (!['--watch', '--once'].includes(mode)) throw new Error('Invalid arguments')
  const config = json(join(root, 'app', 'google-services.json'))
  const client = config.client.find(c => c.client_info.android_client_info?.package_name === pkg)
  const id = client.client_info.mobilesdk_app_id
  const paths = ['intermediates/apk', 'outputs/apk'].map(dir =>
    join(root, 'app/build', dir, 'debug/app-debug.apk')).filter(existsSync)
  if (!paths.length) throw new Error('Missing debug APK')
  const digests = new Set(await Promise.all(paths.map(apkDigest)))
  const end = started + 90000
  const connected = devices()
  if (mode === '--watch') await sleep(1500)
  const handled = new Set()
  do {
    for (const serial of connected) {
      if (handled.has(serial)) continue
      let token
      try { token = candidate(serial, id, digests) } catch { continue }
      if (!token) continue
      handled.add(serial)
      try { await register(config, client, token) }
      catch {
        report('App Check: registration failed. Check npm dependencies and Firebase permissions.')
        process.exitCode = 1
      }
    }
    if (mode === '--once' || handled.size === connected.length) break
    await sleep(3000)
  } while (Date.now() < end)
  if (!handled.size) report('App Check: no matching foreground debug app found.')
}
main().catch(() => {
  report('App Check: registration failed. Check adb, npm dependencies and Firebase project permissions.')
  process.exitCode = 1
})
