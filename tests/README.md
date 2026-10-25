# ServerGuard tests

Black-box tests against a running server. They connect like a client and check whether ServerGuard drops, blocks or bans.

## Setup

Needs Node.js 20 or newer.

```
cd tests
npm install
```

## Important: your IP must not be exempt

Loopback and LAN addresses are never throttled or banned. Either run the tests from another network (a VPS, a phone hotspot), or set `"exemptLocal": false` in `config/serverguard.json` and restart the server. Set it back to `true` afterwards.

## Run

```
node serverguard-test.mjs <test> [--host h] [--port p] [--version v] [--count n] [--username n] [--auth offline|microsoft]
```

| Test | What it does | Pass when |
|------|--------------|-----------|
| `status` | One server list ping | The server answers |
| `ping-flood` | 40 pings in a row | Later pings are dropped (default limit: 20 per 10 s) |
| `login-flood` | 15 login handshakes in a row | Later logins are dropped (default limit: 6 per 10 s) |
| `unlisted` | Login with a non-whitelisted name, then a second one | The second attempt is dropped (IP banned) |

Exit code is 0 on pass and 1 on fail. Each result is also visible in the server log and to online operators in-game.

## After a test

- Flood tests put your IP on a temp block (10 minutes, doubling per strike). Run `/serverguard reset` before the next test. Three strikes lead to an IP ban, so reset between runs.
- The `unlisted` test bans your IP. Run `/pardon-ip <your ip>`.

## Notes

- The client library knows Minecraft up to 26.1. The tests use that protocol version by default. Flood tests work anyway because ServerGuard acts on the handshake, before the version check.
- The `unlisted` ban happens in the vanilla login check. On an `online-mode=true` server that check is only reached after Mojang authentication, so an anonymous bot is stopped by the flood protection, not by the name ban. To test the name ban there, use `--auth microsoft` with a real account that is not on the whitelist. On an `online-mode=false` test server the default `offline` works.
