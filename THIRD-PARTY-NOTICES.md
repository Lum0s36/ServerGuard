# Third-Party Notices

ServerGuard itself is licensed under the MIT License (see `LICENSE`).

The release jar (`serverguard-<version>.jar`) contains only ServerGuard's own code and resources. No third-party code, library, texture or data is bundled or shipped in it (no Jar-in-Jar, no shading). The components below are only referenced at build or run time and are installed separately by whoever builds or runs the mod, under their own licenses.

## Required at run time (not distributed)

| Component | Use | License | Source |
|---|---|---|---|
| Minecraft: Java Edition (server) | The game ServerGuard hooks into with mixins. No Minecraft code or assets are included in this repository or the jar. | Minecraft EULA | https://www.minecraft.net/eula |
| Fabric Loader | Mod loader, required | Apache-2.0 | https://github.com/FabricMC/fabric-loader |
| Fabric API | Required (`fabric-api`) | Apache-2.0 | https://github.com/FabricMC/fabric-api |

## Optional at run time (not distributed)

| Component | Use | License | Source |
|---|---|---|---|
| Grim Anticheat (`grimac`) | Optional soft dependency. `GrimLink` is only loaded when the mod is present and talks to it through GrimAPI. Grim is never bundled; install it separately. | GPL-3.0 | https://github.com/GrimAnticheat/Grim |

## Build-time only (not distributed)

| Component | Use | License | Source |
|---|---|---|---|
| GrimAPI | `compileOnly`, the API types `GrimLink` compiles against; not included in the jar | MIT | https://github.com/GrimAnticheat/GrimAPI |
| JetBrains Annotations | `compileOnly` | Apache-2.0 | https://github.com/JetBrains/java-annotations |
| Fabric Loom | Gradle plugin | MIT | https://github.com/FabricMC/fabric-loom |
| Gradle Wrapper (`gradlew`, `gradle/wrapper/`) | Build launcher, checked into the repository | Apache-2.0 | https://github.com/gradle/gradle |

## Development and test tools (not distributed)

These are not part of the release build and are not included in the repository. They are used only for local tests and are supplied by the developer on the command line or via npm.

| Component | Use | License | Source |
|---|---|---|---|
| minecraft-protocol (npm) and its dependencies | Black-box test script in `tests/`, installed with `npm install` | MIT (dependencies: MIT, ISC, BSD-2/3-Clause, Apache-2.0, CC0-1.0) | https://github.com/PrismarineJS/node-minecraft-protocol |
| JEI | Optional mod for `JeiGiveTest` (`-PextraMods`) | MIT | https://github.com/mezz/JustEnoughItems |

## Tested with

The cheat heuristics and the Grim link were also tested by hand against the Scurr cheat client, which is private software. No Scurr code, jar or test code is part of this repository.

## Ideas, not code

The heuristics in `Activity` are written from scratch. Check names and ideas (scaffolding, breaking, multi-actions, packet order) were inspired by the public documentation and behavior of open-source anti-cheats such as GrimAC, Themis and NoCheatPlus. No source code from these projects was copied.
