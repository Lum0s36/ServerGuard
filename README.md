# ServerGuard
## Server-Side Only
## YOUR MATES WILL BE IP-BANNED IF NOT WHITELISTED!
Server-side protection against login spam and connection floods on a whitelisted Minecraft server.

Fabric mod for **Minecraft 26.3**. **Server only, no client mod**: install it on the server, nothing on the clients. Licensed under the [MIT License](LICENSE).

## Features

- **Ban on unlisted logins:** a login attempt with a name that is not on the whitelist puts the IP on the vanilla IP ban list (`banned-ips.json`). Names that look like bots are marked "likely bot" in the reason.
- **Trusted IPs:** an IP that logged in as a whitelisted player is remembered for `trustDays` and is never banned or throttled. Loopback, LAN and `exemptIps` are exempt too.
- **Flood protection at the handshake:**
  - banned IPs are dropped before Mojang authentication
  - per-IP rate limit for logins and server list pings
  - temp block that doubles per strike, IP ban after `strikesBeforeBan` strikes
  - global lockdown above `lockdownPerSecond` new connections per second: only trusted IPs get in
- **Admin menu in the pause menu (no client mod):** every operator and every admin gets a `ServerGuard` entry in the ESC menu, built from vanilla dialogs that the server sends. What it offers depends on the level: operators 1-2 get the player list (online first, then offline by last seen, with operator level); operator 3 also sees the name ban list; operator 4 and admins also get Kick, Ban and the unban buttons for name bans (click a ban entry). Everything about IPs (IP ban list, Ban IP, IP unban) is for admins only. Ban and Ban IP ask for a duration (a cycle button: 1 hour, 1 day, 3 days, 1 week, 1 month, 3 months, Permanent = 5 years, default Permanent). Bans and unbans ask for confirmation, every click is checked again on the server, and every action is logged. Name-banned players are not in the player list, only in the name ban list. When a ban is lifted (menu, `/pardon` or any other way) the player returns to the player list, online or offline, marked `recently unbanned` for three days. Players who are not operators do not get the entry. The menu is in German or English, following the client language.
- **IPs are admin business:** banning and unbanning IPs is for admins and the console only. Operators 1-4 get no IP ban list, no Ban IP button, `/ban-ip` and `/pardon-ip` are refused, `/banlist` leaves the IP bans out, and the in-game alerts that carry addresses (flood, unlisted login) go to admins only. ServerGuard remembers the addresses players joined from (in `config/serverguard-players.json`). An admin sees the banned-IP list with the presumed players behind each address (everyone who joined from it) and can unban from there, and gets Ban IP for offline players too, using their last known address.
- **ServerGuard admin (operator level 5, but not an operator):** listed in `config/serverguard-admins.json`. An admin has every permission, like the server console: all vanilla commands, command blocks and every mod that checks the player's permission level (WorldEdit and the like). An admin also uses the whole menu, acts on everyone and receives the audit log in the chat (lines starting with `[SG]`).
- **Admins are hidden from operators 1-4:** in the menu's player list an admin appears as an ordinary operator of level 4, an admin's commands are not announced to operators (`[Name: ...]`), and `/deop` on an admin answers like for any non-operator. The audit log in chat is only for admins; operators never get it.
- **Deop, kick and ban only downwards:** an operator can deop, kick or ban only players of a lower level (non-operators count as level 0). This holds for `/deop`, `/kick`, `/ban`, `/ban-ip` and the menu. Exception: an operator of level 4 can kick an admin, but not ban one. Admins and the console are unrestricted. The refusal reads the same for an admin as for an equal operator.
- **Audit log (console and admin chat):** every command a player sends is written to the server console and `logs/latest.log` with name, UUID, IP, op level, dimension and position. Unknown, invalid or not permitted commands are marked `[REJECTED]`. Command block and command minecart edits (also denied ones) and illegal characters in chat or commands are logged as `ALERT`. The log is sent to nobody except the console and the chat of ServerGuard admins, not even to operators level 4, and ignores `sendCommandFeedback`, `logAdminCommands` and `commandBlockOutput`. Turn it off with `auditLog`.
- **Cheat hints (log only, nobody is kicked or banned):** creative building is summed up once the player was idle for 30 s (`BUILD <player> in CREATIVE mode (cheated): placed 378 blocks (stone x300, ...)`), enchanted items taken or dropped from the creative menu are logged with their levels (`above vanilla max` is flagged), and commands that mention enchantments get `[ENCHANTED ITEM]`. Heuristics log `SUSPECT` lines: a better tool switched in right before breaking (AutoTool-like), blocks or doors used while not looking at them (AutoDoors, printer, scaffold, schematic-like) and more than 10 blocks placed per second (client WorldEdit, schematic-like). Modelled on GrimAC checks: block break without arm swing (NoSwingBreak), several blocks broken or 3+ placed in one tick (MultiBreak, MultiPlace), hit point outside the clicked block (InvalidPlaceCursor), block use against air (AirPlace), use from more than 6.5 blocks (FarPlace), block actions while using an item (MultiActions). These are hints, not proof; players doing legit schematic building can show up too.
- **Error and debug log (file only):** errors of the mod itself (failed config, trusted-IP or ban list saves, any bug in a hook) always go to `serverguard.log` in the server root, never to the console or a player. With `debugLog` true it also gets debug lines. The file rotates at 5 MB (`serverguard.log.1`). A bug in an audit hook can no longer disturb a player: it is caught and written there.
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

### ServerGuard commands

| Command | Who | What it does |
|---------|-----|--------------|
| `/serverguard menu` | every operator, admins | Opens the menu (same as the pause-menu entry); what it shows depends on the level, see Features |
| `/serverguard status` | gamemaster (operator 2+), admins | Tracked and trusted IPs, dropped connections, flood blocks, bans, lockdown state |
| `/serverguard testmode on\|off` | gamemaster, admins | Guard loopback/LAN too (runtime only, max 15 min). Off pardons IPs banned during the test. Used by the test script |
| `/serverguard reset` | gamemaster, admins | Clears all temp blocks and the lockdown (bans stay) |

| `/serverguard admin add <uuid or name>` | console, rcon, admins | Makes a player an admin (writes `config/serverguard-admins.json`). A name works for players who have been on the server |
| `/serverguard admin remove <uuid or name>` | console, rcon, admins | Takes the admin role away |
| `/serverguard admin list` | console, rcon, admins | Lists the entries of the admin file |
| `/serverguard admin reload` | console, rcon, admins | Reads the admin file again after you edited it |

The `admin` commands exist only for the console, rcon and admins: operators of every level cannot run them and do not even get them suggested. The change is announced to the console and to admins, never to operators.

### Vanilla commands with changed rules

ServerGuard does not add these commands, it changes who may use them and on whom:

| Command | Rule |
|---------|------|
| `/deop <player>` | Downwards only: an operator can deop only operators of a lower level. Admins and the console are unrestricted. An admin as target answers like a non-operator |
| `/kick <player>` | Downwards only. Exception: an operator of level 4 may kick an admin |
| `/ban <player>` | Downwards only. An admin cannot be banned by an operator |
| `/ban-ip <ip or player>` | Admins and the console only |
| `/pardon-ip <ip>` | Admins and the console only |
| `/banlist` | Operators see the player bans without the IP bans. Admins and the console see everything |
| every other command | Admins may use all of them, vanilla and mods (WorldEdit and the like), like the console |

To undo a name ban use `/pardon <name>` (operator level 3+) or the menu; the player is then marked "recently unbanned" for three days. Refusals of the rules above read the same whether the target is an admin or an equal operator.

## Admins

Admins are made from the server console (`/serverguard admin add <uuid or name>`, see Commands) or by editing the file `config/serverguard-admins.json`. No in-game operator can promote anyone, because the commands are closed to operators:

```json
{ "admins": ["00000000-0000-0000-0000-000000000000"] }
```

Use UUIDs. Names in the file also work, but only while the server runs in online mode. The file is read at start and by `/serverguard admin reload`; the console commands change it directly.

Console Commands (server-console access required):

| Command | Rule |
|---------|------|
| `/serverguard admin add <UUID or Name>` | Promotes the specified player as ADMIN. Treat with care |
| `/serverguard admin remove <UUID or Name>` | Removes ADMIN priviledges |
| `/serverguard admin list` | ADMIN List. Console and ADMINs only |
| `/serverguard admin reload` | Refreshes in case the file has been edited manually |

Rules of the menu: nobody can act on themselves, and the downwards rule above applies (the menu shows an admin to operators as an operator of level 4, so an operator of level 4 sees a Kick button there but no Ban button, like on any equal operator). Ban IP needs the player online and refuses an IP that is also yours. Command blocks are not attributable to a player, so they are not covered by the deop rule beyond their own permission level.

Because the menu is a vanilla dialog, vanilla decides where the entry sits in the pause menu (below the other buttons, never over them). It cannot be placed in a corner.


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
| `auditLog` | true | Console-only audit log of player commands and anomalies |
| `debugLog` | false | Debug lines in `serverguard.log` (errors are always written) |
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

`./gradlew runClientGameTest -PgametestOnly=MenuTest` (or `AccessTest`) starts a dedicated server inside a test client, clicks through the real menu and checks the rights. `-PgametestOnly` is required for these runs because it lets the mod load in the test JVM.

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
