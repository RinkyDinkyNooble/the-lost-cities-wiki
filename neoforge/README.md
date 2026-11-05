# The Lost Cities - DevTool, NeoForge

The DevTool for NeoForge, built from one source tree into one jar per Minecraft line.
`mod/` is the Forge 1.20.1 build. This tree shares `core/` with it and copies the rest.

## Jars

| Jar | Minecraft | NeoForge | Lost Cities |
|---|---|---|---|
| `lostcities_devtool-1.21-1.21.1-*.jar` | 1.21, 1.21.1 | 21.0, 21.1 | 8.0.0 to 8.4.6 |
| `lostcities_devtool-1.21.11-*.jar` | 1.21.11 | 21.11 | 9.4.0 to 9.5.6 |

Lost Cities has no release for Minecraft 1.21.2 to 1.21.10, so those have no jar.

1.21 and 1.21.1 share a jar because 1.21.1 is a hotfix of 1.21 and all of Lost Cities 8.x
declares NeoForge `[21.0,)`. 1.21.11 cannot join it: Minecraft renamed `ResourceLocation`
to `Identifier` there, so a class compiled for one does not link on the other.

## Layout

| Path | What it holds | Differs by version |
|---|---|---|
| `../mod/src/main/java/.../core/` | Logic with no game type, shared with Forge | Never |
| `src/main/java/` | Everything written against NeoForge | Never |
| `src/main/resources/` | Mixin config, logo, shared data | Never |
| `src/main/templates/` | `neoforge.mods.toml` | Values only |
| `src/verify/` | Dev-only client driver, never in a jar | Never |
| `targets/<name>/gradle.properties` | Versions, ranges, class renames | Yes |
| `targets/<name>/src/main/java/` | `platform/GameCompat`, `platform/ReloadEvents` | Yes |
| `targets/<name>/src/main/resources/` | `catalogue.json`, `profile_keys.json`, `workshop` dimension type on 1.21.11 | Yes |
| `targets/<name>/src/verify/java/` | `VerifyCompat` | Yes |
| `reference-keys.json` | Keys read from the newest jar of each line, input to the two generated files | Regenerated |

A file under `targets/<name>/src/` replaces the shared file of the same path. Each
target's `GameCompat` has the same methods, so shared code never names a version.

| Change between 1.21.1 and 1.21.11 | Handled by |
|---|---|
| `ResourceLocation`, `ResourceLocationArgument` renamed | `target_renames` in `gradle.properties` |
| Permission checks, click and hover events, block entity load, teleport, spawn position, build height, registry lookup, NBT getters, `pack.mcmeta` format | `GameCompat` |
| `AddReloadListenerEvent` replaced | `ReloadEvents` |
| `dimension_type` fields moved into `attributes` | `targets/1.21.11/src/main/resources` |

## Coverage by Lost Cities version

Every jar patches what a version has. `platform/MixinPlugin` reads the target class at
startup and skips a repair whose code is absent, logging which setting does nothing.
`python mod/tools/check-neoforge-sweep.py` prints the shapes from the jars.

| Feature | Applies on | On older versions |
|---|---|---|
| `detailedFaultReports`, `catchSphereFeatureErrors` | All | The injection point moves; the mixin names each home |
| JSON5, validation, Workshop, commands, client repairs | All | |
| `fixBelowPart` | 8.2.6 and newer, all 9.x | No `belowPart` field, so no test to repair. The setting does nothing |
| `fixFullStreetShape` | 8.3.0 and newer, all 9.x | Older code rolls `nextInt(values().length)`, with no such bug. The setting does nothing |
| Exact floor count on export | All | Before 8.3.0 there is no `overrideFloors`, and a roll is capped at `maxfloors + 1`. An export pins with `minfloors: F, maxfloors: F-1`, and an import reads it back |

The shipped reference (catalogue and profile keys) is generated from 8.4.6 and 9.5.6. On
an older Lost Cities, `/lcdev workshop go` says the reference is newer than the game.

## Differences from Forge 1.20.1

| What | 1.20.1 | 1.21 and later |
|---|---|---|
| A wrong-typed optional asset field | Reads as absent, and the file loads | The server stops at start, with Minecraft naming the file. Measured on 8.4.6 and 9.5.6. `AssetValidator.strictOptionalFields` makes the load check say so, and flag `top: 1`, which 1.20.1 accepted |
| `/forceload add` | Chunks are ready when it answers | Chunks arrive later. `rig.await_loaded` waits |
| A chest's lock | `Lock:"name"` | From 1.21.2, `lock:{items:...}` |

## Faults that are not this mod's

| Fault | Where | Evidence |
|---|---|---|
| `stop` never returns, because the shutdown loop waits on a chunk being re-forced while it unloads | NeoForge 21.0.167 and 21.1.253 | With no mods and the chunk re-forced 0.1 seconds after its ticket went: 3 of 3 on 21.0.167, 6 of 6 on 21.1.253, 0 of 3 on 21.11.45. Rare in play, since it takes a forced chunk at the moment of a stop. The rig waits 5 seconds before every `stop` |
| `Error generating chunk`, `Index -1 out of bounds for length 16` | Lost Cities 8.3.0 to 8.3.2 | 4 of 4 worlds on 8.3.2 with no DevTool. Gone in 8.3.3 |
| A config left by a newer Lost Cities stops an older one starting, as `Bad landscape type: cavernspheres` | Lost Cities 8.2.2 | Clearing `config/lostcities` cures it |

## Build

Needs JDK 21.

```bash
cd neoforge && ./gradlew build
```

Jars land in `targets/<name>/build/libs/`.

## Releasing

`../mod/RELEASING.md` is the procedure. What differs here:

| Step | For these jars |
|---|---|
| Number | One feature number, the Lost Cities line in the suffix: `3.2.0-8.x`, `3.2.0-9.x`. Set `mod_version` in each `targets/<name>/gradle.properties` |
| Audit | No `mcjty/` and no `verify/` entries. `META-INF/neoforge.mods.toml`, `logo.png`, `LICENSE_lostcities_devtool.txt` and `lostcities_devtool.mixins.json` present. No refmap, since NeoForge runs on official names. Around 400 KB |
| Java | Both are compiled for Java 21, class file version 65, and tested on 21.0.12 |
| CurseForge | The first jar is uploaded against both 1.21 and 1.21.1 |
| Changelog | `../mod/description/changelog-<version>.md`, one per jar |

## Reference data

```bash
python testrig/extract-keys.py --write --only 8.4.6 --keys neoforge/reference-keys.json --defaults-from-server
```

```bash
python mod/tools/extract-catalogue.py 8.4.6 neoforge/reference-keys.json neoforge/targets/1.21.1/src/main/resources/data/lostcitiesdevtool/catalogue.json
```

```bash
python mod/tools/extract-profile-keys.py 8.4.6 testrig/downloads/lostcities-1.21-8.4.6.jar neoforge/reference-keys.json neoforge/targets/1.21.1/src/main/resources/data/lostcitiesdevtool/profile_keys.json
```

`--defaults-from-server` reads the `default.json` of the server's last boot, so boot that
version first. Repeat with 9.5.6 and the `1.21.11` target.

## Checks

The checks under `mod/tools` run on any version in `testrig/versions.json`:

```bash
LCRIG_CHECKS=9.5.6 python mod/tools/check-export.py
```

`LCRIG_SERVER` runs on another install, which is how the bundled jar runs on 1.21.1:

```bash
LCRIG_SERVER=neoforge-21.1.253 python testrig/rig.py install 8.4.6 --accept-eula
```

```bash
LCRIG_SERVER=neoforge-21.1.253 python mod/tools/check-neoforge-boot.py 8.4.6
```

Clear `testrig/servers/<server>/config` when moving to an older Lost Cities.

| Check | Answers | Needs |
|---|---|---|
| `check-neoforge-sweep.py` | Each version's shape is one a mixin handles, and every Lost Cities member the built jars use exists there | Nothing running |
| `check-neoforge-boot.py` | Each version boots with the built jar and holds the right patches | One server boot per version |
| `check-neoforge-client.py` | Client mixins apply, the Cities button re-anchors, right click cycles back, Customize survives a null list | A game window per version |

## Adding a Minecraft version

1. Add the Lost Cities jars and a server to `testrig/versions.json`.
2. Copy the closest `targets/<name>/`, change its `gradle.properties`, add it to `settings.gradle`.
3. Build. Each compile error is a `GameCompat` method, or a `target_renames` line for a renamed class.
4. Read every concatenation of a getter whose type changed. `"" + tag.getString(key)` compiles
   on 1.21.11 and would print `Optional[...]`, so it goes through `GameCompat`.
5. Generate its reference data.
6. Run `check-neoforge-sweep.py`, then `check-neoforge-boot.py`, then `check-neoforge-client.py`, then the suite.
