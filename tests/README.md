# ServerGuard tests

Interactive black-box tests against a running server. They connect like a client and check whether ServerGuard drops, blocks or bans. Nothing has to be configured beforehand: the script asks for everything.

## Run

Needs Node.js 20 or newer.

```
cd tests
npm install
node serverguard-test.mjs
```

The script asks for host, port, which tests to run and whether to use RCON.

## Test mode (reverts itself)

Loopback and LAN addresses are normally never throttled or banned, so a local test would show nothing. The script therefore switches on **test mode** (`/serverguard testmode on`) for the run:

- it is runtime only and never written to a file
- it ends with `/serverguard testmode off`, which also clears all blocks and pardons every IP banned during the test
- the script switches it off at the end, on an error and on Ctrl+C
- the server switches it off by itself after 15 minutes and on shutdown

With **RCON** (`enable-rcon=true` in `server.properties`) the script runs the commands itself. Without RCON it tells you which command to type into the server console and waits for Enter.

## Tests

| Test | What it does | Pass when |
|------|--------------|-----------|
| Ping flood | 40 server list pings in a row | Later pings are dropped (default limit: 20 per 10 s) |
| Login flood | 15 login handshakes in a row | Later logins are dropped (default limit: 6 per 10 s) |
| Unlisted name | Login with a non-whitelisted name, then a second one | The second attempt is dropped (IP banned) |

Exit code is 0 when everything passed and 1 otherwise. Every action also shows up in the server log and to online operators in-game.

## Notes

- The client library knows Minecraft up to 26.1, so that is the default protocol version. Flood tests work anyway because ServerGuard acts on the handshake, before the version check.
- On an `online-mode=true` server the vanilla whitelist check is only reached after Mojang authentication. An anonymous bot is stopped by the flood protection, not by the name ban. For the unlisted test there, choose `microsoft` auth with a real account that is not on the whitelist. On an `online-mode=false` server `offline` works.
- If your IP is a trusted IP (it logged in as a whitelisted player), nothing is dropped. Test from an IP that never played.
