# ServerGuard
## Server-Side Only
## YOUR MATES WILL BE IP-BANNED IF NOT WHITELISTED!
Server-side protection against login spam and connection floods on a whitelisted Minecraft server.

Fabric mod for **Minecraft 26.3**. **Server only**, do not install it on clients. Licensed under the [MIT License](LICENSE).

## Features

- **Ban on unlisted logins:** a login attempt with a name that is not on the whitelist puts the IP on the vanilla IP ban list (`banned-ips.json`). Names that look like bots are marked "likely bot" in the reason.
- **Trusted IPs:** an IP that logged in as a whitelisted player is remembered for `trustDays` and is never banned or throttled. Loopback, LAN and `exemptIps` are exempt too.
- **Flood protection at the handshake:**
  - banned IPs are dropped before Mojang authentication
  - per-IP rate limit for logins and server list pings
  - temp block that doubles per strike, IP ban after `strikesBeforeBan` strikes
  - global lockdown above `lockdownPerSecond` new connections per second: only trusted IPs get in
- **Visible actions:** every ban, flood block and lockdown is written to the server log and sent in-game to online operators, for example `Login attempt of Xyz123 from 1.2.3.4 (likely bot) -> banned: not whitelisted`.

## Requirements

| What | Version |
|------|---------|
| Minecraft | 26.3 |
| [Fabric Loader](https://fabricmc.net/use/) | 0.19.5 or newer |
| [Fabric API](https://modrinth.com/mod/fabric-api) | required |

The server needs `white-list=true`, otherwise nobody counts as unlisted.

## Installation

1. Install Fabric Loader and Fabric API on the server.
2. Download `serverguard-<version>.jar` from the [Releases](../../releases) page.
3. Put the jar in the server's `mods` folder and start the server.
4. Look for `ServerGuard active` in `logs/latest.log`.

## Commands

Requires gamemaster permission level.

| Command | What it does |
|---------|--------------|
| `/serverguard status` | Tracked and trusted IPs, dropped connections, flood blocks, bans, lockdown state |
| `/serverguard testmode on\|off` | Guard loopback/LAN too (runtime only, max 15 min). Off pardons IPs banned during the test. Used by the test script |
| `/serverguard reset` | Clears all temp blocks and the lockdown (bans stay) |

To undo a ban use `/pardon-ip <ip>`.

## Configuration

The file `config/serverguard.json` is created on first start. Changes apply after a restart.

| Option | Default | Meaning |
|--------|---------|---------|
| `banUnlisted` | true | Ban the IP of every non-whitelisted login attempt |
| `banHours` | 0 | Ban length in hours, 0 = permanent |
| `protectTrustedIps` | true | Never auto-ban trusted IPs |
| `trustDays` | 90 | Days until a trusted IP is forgotten |
| `exemptLocal` | true | Loopback and LAN addresses are never throttled or banned. Set to false to always guard local addresses |
| `exemptIps` | [] | Extra IPs that are never throttled or banned |
| `floodProtection` | true | Flood protection on or off |
| `windowSeconds` | 10 | Rate window per IP |
| `maxLoginsPerWindow` | 6 | Login handshakes per IP and window |
| `maxPingsPerWindow` | 20 | Server list pings per IP and window |
| `tempBlockMinutes` | 10 | First temp block, doubles per strike |
| `strikesBeforeBan` | 3 | Strikes until an IP ban, 0 = never |
| `lockdownPerSecond` | 40 | New untrusted connections per second that trigger lockdown |
| `lockdownSeconds` | 60 | Lockdown length |
| `maxTrackedIps` | 50000 | Memory cap for tracked IPs |

Trusted IPs are stored in `config/serverguard-trusted.json`.

## Good to know

- **Limit:** ServerGuard works at application level. A volumetric DDoS has to be stopped by your router, provider or tunnel.
- Behind a proxy or tunnel every player may share one IP. Add it to `exemptIps`, otherwise it can be throttled.
- A player who mistypes the name once is banned unless the IP is trusted. Use `/pardon-ip`.

## Testing

`tests/` has a black-box test script (Node.js and [minecraft-protocol](https://github.com/PrismarineJS/node-minecraft-protocol)) that checks the ping limit, the login limit and the unlisted-name ban against a live server. It asks for everything and switches test mode on and off by itself. See [tests/README.md](tests/README.md).

## Building

```
./gradlew build
```

The jar is written to `build/libs/`. The **Build & Release** workflow builds and publishes a GitHub release.

## Bugs and feedback

Please open an issue on the [issue tracker](../../issues) and include your Minecraft, Fabric and mod versions.

## License

MIT. See [LICENSE](LICENSE).
