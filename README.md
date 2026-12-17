# ServerGuard
WIP: GRIM integration incomplete (should be FALSE/OFF by default), thus inaccurate. Should not be used if not for testing purposes.
GRIM Anti-Cheat: Optional soft dependency. GrimLink is only loaded when the mod is present and talks to it through GrimAPI. Grim is never bundled; install it separately.
## Server-Side Only
## YOUR MATES WILL BE IP-BANNED IF NOT WHITELISTED!
Server-side protection against login spam and connection floods on a whitelisted Minecraft server.

Fabric mod for **Minecraft 26.3**. **Server only, no client mod**: install it on the server, nothing on the clients. Licensed under the [MIT License](LICENSE).

## Features

- **Unlisted logins:** a login with a non-whitelisted name puts the IP on the vanilla IP ban list. IPs that logged in as a whitelisted player are trusted for `trustDays` and never banned or throttled (LAN and `exemptIps` too).
- **Flood protection:** per-IP rate limit for logins and pings, temp blocks that double per strike, IP ban after `strikesBeforeBan`, global lockdown (trusted IPs only) above `lockdownPerSecond`.
- **Pause-menu entry (no client mod):** vanilla dialogs sent by the server, for operators and admins, in German or English by client language. Operators 1-2: player list. Operator 3: plus name ban list. Operator 4 and admins: plus Kick, Ban (with duration), Forget (hides an offline player from the list until they join again) and unban. Clicking a name shows details (UUID, first and last login, playtime, blocks placed/broken, ban data); the player list has Kick/Ban/Forget next to each name and the ban lists an Unban button. A search (name, UUID; admins also addresses) covers players and ban lists, every player once; banned players show as ban entries with Unban. Buttons that do not apply are greyed out with a tooltip that says why. The search matches parts of names (substring, case-insensitive); UUIDs (6+ hex characters) and, for admins, addresses (text with a dot or colon) only when the text looks like one; both ban lists have the same input line. A name or IP the server does not know shows an extra row to ban it (the name is checked with Mojang in online mode, the IP for validity), with reason and duration. A Whitelist screen (operator 3 views, operator 4 and admins change) has Whitelist add with a name field on top, Remove per entry and a reload; the player list, the search and the details have a whitelist remove button too. A name ban takes the player off the whitelist automatically (also `/ban`). IP bans, Ban IP and the OP 1-4 / ADMIN / Deop buttons are admin-only. Every click is checked again on the server and logged.
- **Admin (operator level 5):** listed in `config/serverguard-admins.json`. Has every permission like the console, uses the whole menu and receives the audit log in chat (`[SG]`), which each admin can switch off for themselves.
- **Admins are hidden from operators 1-4:** shown as an ordinary level 4 operator, no command broadcast, `/deop` answers like for a non-operator.
- **Deop, kick and ban only downwards.** Exception: an operator 4 may kick (not ban) an admin. Admins and the console are unrestricted.
- **Audit log (console and admin chat only):** every player command with name, UUID, IP, level and position (`[REJECTED]` if refused), `ALERT` for command block edits and illegal characters. Switch off with `auditLog`.
- **Cheat hints (log only, nobody is punished):** `BUILD` summary of creative building, creative-menu items and items given by JEI cheat packets (`ITEMS`, enchanted ones with levels), and `SUSPECT` lines (AutoTool, AutoDoors/printer, NoSwingBreak, MultiBreak/MultiPlace, InvalidPlaceCursor, AirPlace, FarPlace, MultiActions). Hints, not proof.
- **Grim Anticheat (optional):** if the Grim mod is installed, its flags are summed up as `SUSPECT GRIM` audit lines. `grimMode` chooses what else happens: `LOG` (default) nothing, `WARN` a chat warning to the player, `BAN` a ladder per offence (`grimLadder`: warn, kick, 1 day, 1 week, 1 month, permanent; a heavy score skips steps). Admins change all of it in the menu entry "Grim anti-cheat" or with `/serverguard grim`. Every flag adds the weight of its check (`grimWeights`) to a score; admins are never warned, kicked or banned, and neither are operators unless an admin switched on `grimPunishOps` (test mode); then an admin can protect single operators in their details ("Protect against AC kicks & bans"), who only get a message "(Protected OP: TestMode)" instead.
- **Dupe check:** tools, armor and enchanted single items get an id in their custom data; the same id twice at once (inventories, ender chests, cursor, dropped items) is logged as `DUPE` with the holders. Chests in the world are not scanned. Off with `dupeCheck`.
- **Own log:** errors always, debug lines with `debugLog`, in `serverguard.log` (file only, rotates at 5 MB).
- **Alerts:** bans, flood blocks and lockdowns go to the server log and to online operators (addresses only to admins).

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
| `/serverguard grim [log\|warn\|ban]` | console, rcon, admins | Shows or sets what Grim flags lead to (saved in `serverguard.json`; hidden from operators). The menu entry "Grim anti-cheat" (admins) edits the mode, thresholds, ladder and check weights in game |
| `/serverguard log [on\|off]` | admins | Hides or shows the audit log in your own chat (toggle without argument; also a button in the menu, saved in `config/serverguard-logoff.json`). Switching on shows what was missed (last 500 lines kept). The console always logs |
| `/serverguard admin add <uuid or name>` | console, rcon, admins | Makes a player an admin (writes `config/serverguard-admins.json`). A name works for players who have been on the server |
| `/serverguard admin remove <uuid or name>` | console, rcon, admins | Takes the admin role away |
| `/serverguard admin list` | console, rcon, admins | Lists the entries of the admin file |
| `/serverguard admin reload` | console, rcon, admins | Reads the admin file again after you edited it |

The `admin` commands are hidden from operators and announced only to the console and admins.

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

Unban with `/pardon <name>` (operator 3+) or the menu; the player is marked "recently unbanned" for three days.

## Admins

Made with `/serverguard admin add` from the console or by editing `config/serverguard-admins.json`; no operator can promote anyone:

```json
{ "admins": ["00000000-0000-0000-0000-000000000000"] }
```

Use UUIDs (names only work in online mode). The file is read at start and by `/serverguard admin reload`.

Console Commands (server-console access required):

| Command | Rule |
|---------|------|
| `/serverguard admin add <UUID or Name>` | Promotes the specified player as ADMIN. Treat with care |
| `/serverguard admin remove <UUID or Name>` | Removes ADMIN priviledges |
| `/serverguard admin list` | ADMIN List. Console and ADMINs only |
| `/serverguard admin reload` | Refreshes in case the file has been edited manually |

Menu: nobody can act on themselves; Ban IP refuses an IP that is also yours. Vanilla decides where the pause-menu entry sits.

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
| `auditLog` | true | Audit log of player commands and anomalies (console and admin chat) |
| `dupeCheck` | true | Item ids and `DUPE` log lines |
| `grimLink` | true | Write flags of Grim Anticheat (if installed) to the audit log |
| `grimMode` | LOG | `LOG`, `WARN` or `BAN`: what Grim flags lead to |
| `grimActionScore`, `grimSevereScore` | 20, 60 | Score for the next ladder step; score that skips a step (twice: two) |
| `grimWindowSeconds`, `grimActionCooldownSeconds`, `grimForgiveDays` | 600, 60, 60 | Time a flag counts, pause between steps, days until the offence count starts again |
| `grimPunishOps` | false | Test mode: operators are punished like players; admins can protect single ones in the player details |
| `grimLadder` | warn, kick, 1d, 1w, 1m, perm | Step per offence; bans as `<n>h/d/w/m` or `perm` (5 years) |
| `grimWeights`, `grimDefaultWeight` | see file, 1 | Score of one flag by lower-case check name |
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

`./gradlew runClientGameTest -PgametestOnly=MenuTest` (or `AccessTest`) clicks through the real menu in a test client. `tests/` has a Node.js script that checks the rate limits and the unlisted-name ban against a live server, see [tests/README.md](tests/README.md).

## Building

```
./gradlew build
```

The jar is written to `build/libs/`. The **Build & Release** workflow builds and publishes a GitHub release.

## Bugs and feedback

Please open an issue on the [issue tracker](../../issues) and include your Minecraft, Fabric and mod versions.

## License

MIT. See [LICENSE](LICENSE). Third-party components and their licenses: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
