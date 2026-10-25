#!/usr/bin/env node
// Black-box tests for ServerGuard against a live server. See tests/README.md.
import mc from 'minecraft-protocol'

const USAGE = `Usage: node serverguard-test.mjs <test> [options]

Tests:
  ping-flood   burst of server list pings, expects the later ones to be dropped
  login-flood  burst of login handshakes, expects the later ones to be dropped
  unlisted     one login with a non-whitelisted name, expects a kick and an IP ban
  status       one plain ping, checks that the server is reachable

Options:
  --host <h>       server host (default localhost)
  --port <p>       server port (default 25565)
  --version <v>    protocol version of the client lib (default 26.1)
  --count <n>      connections per burst (default: 40 pings, 15 logins)
  --username <n>   name for the unlisted test (default: random bot-like name)
  --auth <a>       offline | microsoft (default offline; online-mode servers need microsoft for 'unlisted')

Your IP must not be exempt: loopback and LAN are skipped unless "exemptLocal": false is set in config/serverguard.json.
After a flood test run /serverguard reset (and /pardon-ip <ip> after 'unlisted').`

const argv = process.argv.slice(2)
const test = argv[0]
const opt = {}
for (let i = 1; i < argv.length; i += 2) {
  if (!argv[i]?.startsWith('--')) { console.error(USAGE); process.exit(2) }
  opt[argv[i].slice(2)] = argv[i + 1]
}
const host = opt.host ?? 'localhost'
const port = Number(opt.port ?? 25565)
const version = opt.version ?? '26.1'
const auth = opt.auth ?? 'offline'

const ok = (m) => console.log(`  PASS  ${m}`)
const bad = (m) => console.log(`  FAIL  ${m}`)

/** Plain text of a chat component / NBT-ish kick reason. */
function text(r) {
  if (r == null) return ''
  if (typeof r === 'string') {
    try { return text(JSON.parse(r)) } catch { return r }
  }
  const v = r.value ?? r
  if (typeof v.text === 'object' && 'value' in v.text) return String(v.text.value) // NBT string
  const parts = [v.text, v.translate].map((x) => (x && typeof x === 'object' ? x.value : x)).filter(Boolean)
  const extra = v.extra ?? v.with
  const sub = Array.isArray(extra) ? extra : Array.isArray(extra?.value?.value) ? extra.value.value : []
  return [...parts, ...sub.map(text)].join(' ').trim()
}

/** Server list ping: 'passed' | 'dropped'. */
async function ping() {
  try {
    await mc.ping({ host, port, version, closeTimeout: 8000, noPongTimeout: 1500 })
    return { result: 'passed' }
  } catch (e) {
    return { result: 'dropped', detail: e.code ?? e.message }
  }
}

/** One login attempt: 'passed' (server talked to us) | 'dropped' (closed silently) | 'kicked' (with reason). */
function login(username, authMode = 'offline') {
  return new Promise((resolve) => {
    let done = false
    let sawPacket = false
    const client = mc.createClient({ host, port, username, version, auth: authMode, hideErrors: true, closeTimeout: 8000 })
    const finish = (r) => {
      if (done) return
      done = true
      clearTimeout(timer)
      try { client.end() } catch { /* already closed */ }
      resolve(r)
    }
    const timer = setTimeout(() => finish({ result: 'dropped', detail: 'timeout' }), 10000)
    client.on('packet', () => { sawPacket = true })
    client.on('encryption_begin', () => finish({ result: 'passed', detail: 'encryption request (online-mode)' }))
    client.on('success', () => finish({ result: 'passed', detail: 'logged in' }))
    for (const ev of ['disconnect', 'kick_disconnect']) {
      client.on(ev, (p) => {
        const reason = text(p.reason)
        finish(reason ? { result: 'kicked', detail: reason } : { result: 'dropped', detail: 'empty disconnect' })
      })
    }
    client.on('error', (e) => finish({ result: 'dropped', detail: e.code ?? e.message }))
    client.on('end', () => finish({ result: sawPacket ? 'passed' : 'dropped', detail: 'connection closed' }))
  })
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const tally = (rs) => rs.reduce((t, r) => ((t[r.result] = (t[r.result] ?? 0) + 1), t), {})

async function flood(name, count, attempt) {
  console.log(`${name}: ${count} connections to ${host}:${port}`)
  const results = []
  // sequential: later attempts must see the block of earlier ones
  for (let i = 0; i < count; i++) results.push(await attempt(i))
  const firstDrop = results.findIndex((r) => r.result === 'dropped')
  console.log(`  results: ${JSON.stringify(tally(results))}, first drop at #${firstDrop < 0 ? '-' : firstDrop + 1}`)
  if (results.every((r) => r.result === 'dropped')) {
    bad('every connection was dropped: server unreachable, IP already blocked (/serverguard reset) or wrong port')
    return false
  }
  if (firstDrop < 0) {
    bad('nothing was dropped: is your IP exempt (loopback/LAN, exemptIps)? Is floodProtection on?')
    return false
  }
  ok(`flood limit kicked in after ${firstDrop} connections`)
  return true
}

async function run() {
  switch (test) {
    case 'status': {
      const r = await ping()
      r.result === 'passed' ? ok('server answered the ping') : bad(`no answer (${r.detail})`)
      return r.result === 'passed'
    }
    case 'ping-flood':
      return flood('ping-flood', Number(opt.count ?? 40), ping)
    case 'login-flood':
      return flood('login-flood', Number(opt.count ?? 15), (i) => login(`SgTest${i}`))
    case 'unlisted': {
      const name = opt.username ?? `Bot${Math.floor(100000 + Math.random() * 900000)}`
      console.log(`unlisted: login as ${name} (auth ${auth})`)
      if (auth === 'offline') console.log('  note: an online-mode server never reaches the whitelist check without a real account, use --auth microsoft')
      const first = await login(name, auth)
      console.log(`  first attempt: ${first.result} (${first.detail})`)
      await sleep(1500)
      const second = await login(name, auth)
      console.log(`  second attempt: ${second.result} (${second.detail})`)
      if (first.result === 'dropped') {
        bad(`first attempt was already dropped (${first.detail}): server unreachable or IP blocked`)
        return false
      }
      const banned = second.result === 'dropped'
      if (first.result === 'passed' && /encryption/.test(first.detail ?? '')) {
        bad('server is in online-mode and the client could not authenticate, the whitelist check was not reached')
        return false
      }
      banned ? ok('IP is banned after the unlisted login (connection dropped)') : bad('second attempt was not dropped: no ban (trusted/exempt IP, banUnlisted off, or whitelist off)')
      console.log('  check the server log / banned-ips.json, then /pardon-ip <your ip>')
      return banned
    }
    default:
      console.error(USAGE)
      process.exit(2)
  }
}

run().then((pass) => process.exit(pass ? 0 : 1))
