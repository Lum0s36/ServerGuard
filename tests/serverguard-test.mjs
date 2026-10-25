#!/usr/bin/env node
// Interactive black-box tests for ServerGuard against a live server. See tests/README.md.
// Test mode is enabled on the server for the run and switched off again on exit or Ctrl+C.
import mc from 'minecraft-protocol'
import net from 'node:net'
import readline from 'node:readline/promises'

const rl = readline.createInterface({ input: process.stdin, output: process.stdout })
const ask = async (q, def) => {
  const a = (await rl.question(def === undefined ? `${q}: ` : `${q} [${def}]: `)).trim()
  return a === '' && def !== undefined ? String(def) : a
}
const yes = async (q, def) => /^y/i.test(await ask(`${q} (y/n)`, def ? 'y' : 'n'))

const ok = (m) => console.log(`  PASS  ${m}`)
const bad = (m) => console.log(`  FAIL  ${m}`)
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const tally = (rs) => rs.reduce((t, r) => ((t[r.result] = (t[r.result] ?? 0) + 1), t), {})

// ---- RCON (optional, to switch test mode automatically) ----
function rconConnect(host, port, password) {
  return new Promise((resolve, reject) => {
    const sock = net.connect(port, host)
    let buf = Buffer.alloc(0)
    let nextId = 1
    const waiting = new Map()
    const send = (type, body) => new Promise((res) => {
      const id = nextId++
      const b = Buffer.from(body, 'utf8')
      const p = Buffer.alloc(14 + b.length)
      p.writeInt32LE(10 + b.length, 0)
      p.writeInt32LE(id, 4)
      p.writeInt32LE(type, 8)
      b.copy(p, 12)
      waiting.set(id, res)
      sock.write(p)
    })
    sock.on('data', (d) => {
      buf = Buffer.concat([buf, d])
      while (buf.length >= 4 && buf.length >= 4 + buf.readInt32LE(0)) {
        const len = buf.readInt32LE(0)
        const id = buf.readInt32LE(4)
        const body = buf.toString('utf8', 12, 4 + len - 2)
        buf = buf.subarray(4 + len)
        const w = waiting.get(id === -1 ? 1 : id)
        if (w) { waiting.delete(id === -1 ? 1 : id); w({ id, body }) }
      }
    })
    sock.on('error', reject)
    sock.on('connect', async () => {
      const r = await send(3, password)
      if (r.id === -1) { sock.destroy(); return reject(new Error('RCON password rejected')) }
      resolve({
        run: async (cmd) => (await send(2, cmd)).body,
        close: () => sock.destroy()
      })
    })
    setTimeout(() => reject(new Error('RCON timeout')), 5000)
  })
}

// ---- client helpers ----
/** Plain text of a chat component / NBT-ish kick reason. */
function text(r) {
  if (r == null) return ''
  if (typeof r === 'string') {
    try { return text(JSON.parse(r)) } catch { return r }
  }
  const v = r.value ?? r
  const t = (x) => (x && typeof x === 'object' ? x.value : x)
  const extra = v.extra ?? v.with
  const sub = Array.isArray(extra) ? extra : Array.isArray(extra?.value?.value) ? extra.value.value : []
  return [t(v.text), t(v.translate), ...sub.map(text)].filter(Boolean).join(' ').trim()
}

/** Server list ping: 'passed' | 'dropped'. */
async function ping(c) {
  try {
    await mc.ping({ host: c.host, port: c.port, version: c.version, closeTimeout: 8000, noPongTimeout: 1500 })
    return { result: 'passed' }
  } catch (e) {
    return { result: 'dropped', detail: e.code ?? e.message }
  }
}

/** One login attempt: 'passed' (server sent bytes, whatever they were) | 'dropped' (closed without a single byte) | 'kicked' (readable reason). */
function login(c, username, auth = 'offline') {
  return new Promise((resolve) => {
    let done = false
    let bytes = 0
    const client = mc.createClient({ host: c.host, port: c.port, username, version: c.version, auth, hideErrors: true, closeTimeout: 8000 })
    const finish = (r) => {
      if (done) return
      done = true
      clearTimeout(timer)
      try { client.end() } catch { /* already closed */ }
      resolve(r)
    }
    // byte count decides: a client of another version may not understand the answer, but an answer proves the server did not drop us
    const closed = (why) => finish(bytes > 0 ? { result: 'passed', detail: `answered (${bytes} bytes), ${why}` } : { result: 'dropped', detail: why })
    const timer = setTimeout(() => closed('timeout'), 10000)
    client.on('connect', () => client.socket.on('data', (d) => { bytes += d.length }))
    client.on('encryption_begin', () => finish({ result: 'passed', detail: 'encryption request (online-mode)' }))
    client.on('success', () => finish({ result: 'passed', detail: 'logged in' }))
    for (const ev of ['disconnect', 'kick_disconnect']) {
      client.on(ev, (p) => {
        const reason = text(p.reason)
        finish(reason ? { result: 'kicked', detail: reason } : { result: 'passed', detail: 'empty disconnect' })
      })
    }
    client.on('error', (e) => closed(e.code ?? e.message))
    client.on('end', () => closed('connection closed'))
  })
}

async function flood(name, count, attempt) {
  console.log(`${name}: ${count} connections`)
  const results = []
  // sequential: later attempts must see the block of earlier ones
  for (let i = 0; i < count; i++) results.push(await attempt(i))
  const firstDrop = results.findIndex((r) => r.result === 'dropped')
  console.log(`  results: ${JSON.stringify(tally(results))}, first drop at #${firstDrop < 0 ? '-' : firstDrop + 1}`)
  if (results.every((r) => r.result === 'dropped')) {
    bad('every connection was dropped: server unreachable, IP already blocked or wrong port')
    return false
  }
  if (firstDrop < 0) {
    bad('nothing was dropped: is test mode on, is floodProtection on, is your IP trusted?')
    return false
  }
  ok(`flood limit kicked in after ${firstDrop} connections`)
  return true
}

async function unlisted(c) {
  const auth = await ask('Auth for the unlisted login (offline = offline-mode server, microsoft = real account NOT on the whitelist)', 'offline')
  const name = await ask('Username (empty = random bot-like name, ignored for microsoft)', '')
  const user = name || `Bot${Math.floor(100000 + Math.random() * 900000)}`
  console.log(`unlisted: login as ${user} (auth ${auth})`)
  const first = await login(c, user, auth)
  console.log(`  first attempt: ${first.result} (${first.detail})`)
  if (first.result === 'dropped') {
    bad(`first attempt was already dropped (${first.detail}): server unreachable or IP blocked`)
    return false
  }
  if (/encryption/.test(first.detail ?? '')) {
    bad('online-mode server and no authenticated account: the whitelist check was not reached (use microsoft auth)')
    return false
  }
  await sleep(1500)
  const second = await login(c, user, auth)
  console.log(`  second attempt: ${second.result} (${second.detail})`)
  if (second.result === 'dropped') {
    ok('IP is banned after the unlisted login (connection dropped)')
    return true
  }
  bad('second attempt was not dropped: no ban (trusted IP, banUnlisted off, whitelist off)')
  return false
}

// ---- main ----
async function main() {
  console.log('ServerGuard live test. Test mode is switched on for the run and off again at the end.\n')
  const c = {
    host: await ask('Server host', 'localhost'),
    port: Number(await ask('Server port', 25565)),
    version: await ask('Client protocol version (lib supports up to 26.1)', '26.1')
  }
  const tests = []
  if (await yes('Ping flood test', true)) tests.push(['ping-flood', () => flood('ping-flood', 40, () => ping(c))])
  if (await yes('Login flood test', true)) tests.push(['login-flood', () => flood('login-flood', 15, (i) => login(c, `SgTest${i}`))])
  if (await yes('Unlisted-name ban test (needs a non-whitelisted account on online-mode servers)', false)) tests.push(['unlisted', () => unlisted(c)])
  if (tests.length === 0) return 0

  let rcon = null
  if (await yes('Use RCON to switch test mode automatically (enable-rcon=true)', false)) {
    rcon = await rconConnect(c.host, Number(await ask('RCON port', 25575)), await ask('RCON password'))
    console.log('  RCON connected')
  }
  const cmd = async (command) => {
    if (rcon) {
      console.log(`  > ${command}: ${(await rcon.run(command)) || 'ok'}`)
    } else {
      await ask(`Run in the server console: ${command}   (Enter when done)`, '')
    }
  }

  let on = false
  const restore = async () => {
    if (!on) return
    on = false
    try {
      await cmd('serverguard testmode off')
    } catch (e) {
      console.log(`Could not switch test mode off (${e.message}). Run "serverguard testmode off" in the server console; it ends by itself after 15 min.`)
    }
  }
  // Ctrl+C / termination: revert, then leave
  for (const sig of ['SIGINT', 'SIGTERM']) {
    process.on(sig, async () => { console.log('\nInterrupted, reverting...'); await restore(); process.exit(130) })
  }

  let allPass = true
  try {
    await cmd('serverguard testmode on')
    on = true
    for (const [name, fn] of tests) {
      // off/on clears blocks and pardons test bans between tests
      if (tests[0][0] !== name) { await cmd('serverguard testmode off'); await cmd('serverguard testmode on') }
      allPass = (await fn()) && allPass
    }
  } finally {
    await restore()
    rcon?.close()
  }
  console.log(allPass ? '\nAll tests passed.' : '\nSome tests failed.')
  return allPass ? 0 : 1
}

main()
  .then((code) => { rl.close(); process.exit(code) })
  .catch((e) => { console.error(e.message); rl.close(); process.exit(1) })
