# ServerGuard tests

Interactive black-box tests against a running server. They connect like a client and check whether ServerGuard drops, blocks or bans. Nothing has to be configured beforehand: the script asks for everything.

## Run

Needs Node.js 20 or newer.

```
cd tests
npm install
node serverguard-test.mjs
```

The script asks for host, port, tests and how to switch test mode. Every question can also be given as a flag, and `--yes` takes all defaults, so a run needs no input at all:

```
node serverguard-test.mjs --yes --server-dir D:\mcserver
```

| Flag | Meaning |
|------|---------|
| `--host`, `--port` | Server address (default localhost:25565) |
| `--version` | Client Minecraft version (default 26.3) |
| `--tests` | Comma list of `ping`, `login`, `unlisted` (default with `--yes`: ping and login) |
| `--server-dir` | Server folder on this PC: automatic test mode via file trigger. Also read from the environment variable `SERVERGUARD_DIR` |
| `--rcon`, `--rcon-port`, `--rcon-password` | Switch test mode via RCON instead |
| `--auth`, `--username` | For the unlisted test (`offline` or `microsoft`) |
| `--yes` | No questions, use defaults |

## Test mode (reverts itself)

Loopback and LAN addresses are normally never throttled or banned, so a local test would show nothing. The script therefore switches on **test mode** for the run:

- it is runtime only and never written to a config
- switching it off clears all blocks and pardons every IP banned during the test
- the script switches it off at the end, on an error and on Ctrl+C
- the server switches it off by itself after 15 minutes and on shutdown

Three ways to switch it, chosen in this order:

1. **File trigger (no setup):** with the server folder (`--server-dir`) the script creates `config/serverguard-test.flag`. The mod checks it every second, switches test mode on and the script waits for the confirmation line in `logs/latest.log`. Deleting the file switches it off. Needs the script and the server on the same PC.
2. **RCON:** with `enable-rcon=true` in `server.properties` the script runs `serverguard testmode on|off`.
3. **Manual:** otherwise it tells you which command to type into the server console and waits for Enter.

From a different network (VPS, mobile hotspot) test mode is not needed at all, because your IP is not local.

## Tests

| Test | What it does | Pass when |
|------|--------------|-----------|
| Ping flood | 40 server list pings in a row | Later pings are dropped (default limit: 20 per 10 s) |
| Login flood | 15 login handshakes in a row | Later logins are dropped (default limit: 6 per 10 s) |
| Unlisted name | Login with a non-whitelisted name, then a second one | The second attempt is dropped (IP banned) |

Exit code is 0 when everything passed and 1 otherwise. Every action also shows up in the server log and to online operators in-game.

## Notes

- `minecraft-protocol` has no data for 26.3 yet. The script reuses the 26.1 data under protocol 777 (26.3). Handshake, ping and login start work with it. If a later version breaks it, pass `--version 26.1`: flood tests still work because ServerGuard acts on the handshake, before the version check.
- On an `online-mode=true` server the vanilla whitelist check is only reached after Mojang authentication. An anonymous bot is stopped by the flood protection, not by the name ban. For the unlisted test there, choose `microsoft` auth with a real account that is not on the whitelist. On an `online-mode=false` server `offline` works.
- If your IP is a trusted IP (it logged in as a whitelisted player), nothing is dropped. Test from an IP that never played.
