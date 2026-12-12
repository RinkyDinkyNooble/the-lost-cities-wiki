# Releasing

Run in order. Every step is a command or a yes/no check. This is the Forge jar's list;
`../neoforge/README.md` has what differs for the NeoForge jars.

## 1. Decide the number

| Change | Bump |
|---|---|
| Fix only | patch, `1.0.1` to `1.0.2` |
| New feature or setting | minor, `1.0.1` to `1.1.0` |
| A world made with the old version stops behaving the same | major |

The mod version tracks changes to this mod, not to Lost Cities. A port that adds
nothing is a minor bump, not the Lost Cities version.

**A parallel line is the exception.** When one Lost Cities line needs its own file
rather than a wider range, the newer target is named in a suffix: `3.0.0` for 7.4.12
and `3.0.0-7.5` for the 7.5 line. Add `-beta` while the suite has had one run against
the new line rather than a release cycle of them.

**The two files carry the same feature number only while both lines move together.**
That held through `3.0.0`, where the second file was the same mod against a different
target. It stopped holding at `3.1.1-7.5`, which carries two import fixes that were
not back-ported to 7.4.12. Once the lines diverge, the number has to say so: a user
picking between the files needs to see which one is ahead. Keep them level where they
are level, and bump where they are not.

```bash
# mod/gradle.properties
mod_version=1.0.2
```

## 2. Build

```bash
cd mod
./gradlew clean build
```

## 3. Audit the jar

```bash
unzip -l build/libs/lostcities_devtool-*.jar
```

- [ ] No `mcjty/` entries
- [ ] `META-INF/mods.toml`, `logo.png`, `LICENSE_lostcities_devtool.txt` present
- [ ] `lostcities_devtool.mixins.json` and `.refmap.json` present
- [ ] Size in the expected range, currently around 650 KB
- [ ] `unzip -p build/libs/*.jar META-INF/mods.toml | grep version` shows the new number

## 4. Test the jar you will ship

Test the exact file, not a rebuild of it. The server checks install the jar
from `build/libs` and remove it afterwards, so do not rebuild between running them
and uploading.

```bash
cd ../..
python mod/tools/check-rig.py
python mod/tools/check-core.py
python mod/tools/check-mixin-targets.py
python mod/tools/check-mixin-applied.py
python mod/tools/check-validator.py
python mod/tools/check-workshop.py
python mod/tools/check-layout.py
python mod/tools/check-tags.py
python mod/tools/check-licence-text.py
python mod/tools/check-profile-order.py
python mod/tools/check-export.py
python mod/tools/check-export-plot.py
python mod/tools/check-import.py
python mod/tools/check-roundtrip.py
python mod/tools/check-import-twice.py
python mod/tools/check-suggest-speed.py
python mod/tools/check-loud-output.py
python mod/tools/check-import-fidelity.py
python mod/tools/check-import-profile.py
python mod/tools/check-multibuilding-size.py
python mod/tools/check-version-and-grow.py
python mod/tools/check-clear.py
python mod/tools/check-part-reuse.py
python mod/tools/check-tag-export.py
python mod/tools/check-conversions.py
python mod/tools/check-sync.py
python mod/tools/check-licence.py
python mod/tools/check-cmd-report.py
python mod/tools/check-cmd-plot.py
python mod/tools/check-cmd-mark.py
python mod/tools/check-cmd-workshop.py
python mod/tools/check-cmd-io.py
python mod/tools/check-cmd-json.py
python mod/tools/check-cmd-schem.py
python mod/tools/check-agent.py
python mod/tools/check-palette-pool.py
python mod/tools/check-config.py
python mod/tools/check-variant-keys.py
python mod/tools/check-variants.py
python mod/tools/check-scattered-variants.py
python mod/tools/check-turn-modded.py
python mod/tools/check-neighbour-leak.py
python mod/tools/check-import-scattered.py
python mod/tools/check-neoforge-sweep.py
python mod/tools/check-neoforge-boot.py
python mod/tools/check-neoforge-client.py
```

The last three are for the NeoForge jars and read their builds in `neoforge/`. There,
`LCRIG_CHECKS=<version>` runs the rest on a NeoForge version, except `check-mixin-targets`,
whose counterpart is `check-neoforge-sweep`. `check-neoforge-client` opens a game window.

The first 43 are the Forge jar's. Nine need no server and finish in seconds each: `check-rig`,
`check-core`, `check-mixin-targets`, `check-validator`, `check-layout`, `check-tags`,
`check-licence-text`, `check-profile-order` and `check-variant-keys`. The other 34 boot at least one
apiece; most take about thirty seconds, `check-config` takes several minutes
because it boots ten times, `check-scattered-variants` takes about ten over its two
boots, and a few others boot two or three times. Run them one at a
time: two servers cannot share the rig.

**Read the exit code, not the tail.** Every one of them exits non-zero on failure,
and piping through `tail` reports `tail`'s status, which is always 0.

- [ ] `check-rig`, the rig's command line answers, and the checks boot the Lost
      Cities version `versions.json` names under `"checks"`
- [ ] `check-mixin-targets`, every injection point resolves in every supported Lost
      Cities version, by exact descriptor and by call count inside its method. Reads
      the jars, needs no server, and is the check that says whether the declared
      version range is honest
- [ ] `check-neoforge-sweep`, every Lost Cities 8.x and 9.x has a shape a mixin handles,
      and every member the built NeoForge jars use. Needs no server
- [ ] `check-neoforge-boot`, each of those versions boots with the built jar, and holds
      the patches it should and only those
- [ ] `check-neoforge-client`, the client-only features work on a real client, on each
      era of Lost Cities
- [ ] `check-mixin-applied`, every server side mixin reached its target on a running
      server. Two worlds, spheres and default, because no single one loads them all
- [ ] `check-validator`, every asset-check rule, and nothing thrown by a malformed
      file
- [ ] `check-profile-order`, the Cities screen cycles one order in both directions.
      The buttons themselves need a client, which the rig does not have
- [ ] `check-workshop`, the dimension and the catalogue
- [ ] `check-export`, the pack generates a city, gold block count non-zero
- [ ] `check-import`, Lost Cities' own pack comes in on 49 plots, and a plot is
      kept as it was imported
- [ ] `check-roundtrip`, the two exports are byte identical and every plot holds
      the blocks it held
- [ ] `check-import-twice`, a second import does not hide the first city, and a
      wipe backs up before it empties
- [ ] `check-suggest-speed`, completion stays inside its budget and the cache
      notices a reload
- [ ] `check-loud-output`, a lookup on a broken pack stays readable
- [ ] `check-import-fidelity`, a shared band keeps its variety and a tagged block
      keeps its NBT
- [ ] `check-import-profile`, a city style only a profile names comes in, and an
      export puts it back on the profile rather than on the world style
- [ ] `check-multibuilding-size`, a footprint past the generated catalogue gets a
      row, and nothing already laid out moves to make space for it
- [ ] `check-version-and-grow`, no bare version number is shown, and a footprint
      can be grown by hand in a workshop that has imported nothing
- [ ] `check-clear`, a confirmed clear leaves nothing standing and a shared short
      name does not block the backup
- [ ] `check-layout`, growing a row moves nothing that already existed
- [ ] `check-part-reuse`, identical levels share one part file
- [ ] `check-tags`, a keep-list and a drop-list mean opposite things
- [ ] `check-core`, `core/` compiles with no Minecraft, loader or Lost Cities on the classpath
- [ ] `check-tag-export`, tagkeys reaches the export and notags turns it off
- [ ] `check-conversions`, a narrower scope wins and adds to the wider
- [ ] `check-export-plot`, one plot exports as a fragment with no world style
- [ ] `check-sync`, a file naming a plot the catalogue lacks is found and laid out
- [ ] `check-licence-text`, a licence is cut to three lines and carrying a notice
      does not wrap it again
- [ ] `check-licence`, a pack's terms are found at both places looked, an oversized
      one is capped, and an export carries what was found
- [ ] `check-cmd-report`, the reading commands answer about a generated city and
      name where each answer came from
- [ ] `check-cmd-plot`, a plot offers the keys its row class really has, the four
      scopes fold most specific first, and every refusal says what would work
- [ ] `check-cmd-mark`, all six marks reach the pack on the entry for the position
      they were placed at
- [ ] `check-cmd-workshop`, the catalogue describes itself, refuses what its codecs
      cannot take, and lays out the same way twice
- [ ] `check-cmd-io`, a pasted command block arrives disarmed unless `run` asks for
      it, and an export will not quietly replace one
- [ ] `check-cmd-json`, `json` answers as data with nothing a person sees lost, `at`
      reaches a plot by name and loads it, and a reply of any length arrives whole
- [ ] `check-cmd-schem`, a script and three file formats build on a plot, `look`
      reads it back as text, pictures and a plan of each level, a pasted plot
      exports, `diff` names the cells that changed and no others, and a note is
      handed on
- [ ] `check-agent`, `agent/lcdev.py` starts and stops the server, runs commands
      as JSON, takes a pack from exported to generated and checked, refuses a
      held port and a server that is not its own, and takes its ports by argument
- [ ] `check-palette-pool`, two buildings past the old pool of 120 export, every
      character is one a slice row can carry, and the pack reads back block for block
- [ ] `check-config`, a toggle changes what the mod does in both directions.
      `fixFullStreetShape` off draws none of the `full` street shape and on draws
      760 of it
- [ ] `check-variant-keys`, the variant keys read, a bad value is reported and not
      thrown, and the four cross-file load checks fire on their cases and nowhere else
- [ ] `check-variants`, rotations, skins, connections, turned multibuildings, city
      skin rules, norepeat and deck, each in both directions over one seed
- [ ] `check-scattered-variants`, the same keys on scattered units: turns, skins,
      connections and the columns under a unit, beside a highway and away from one, and
      with the switch off every unit as Lost Cities has it
- [ ] `check-turn-modded`, a FastPaintings painting stands whole and faces the turned
      way at every turn (needs FastPaintings and Moonlight in `testrig/downloads`)
- [ ] `check-neighbour-leak`, `fixNeighbourLeak` keeps fewer chunk plans alive and
      plans the same
- [ ] `check-import-scattered`, an import reaches the units only `scattered` names
- [ ] No mixin failures in the rig's log:
      `grep -ci "mixin apply failed\|InvalidInjection" testrig/servers/forge-1.20.1-47.4.10/logs/debug.log`
      is 0

## 5. Write the changelog

```bash
mod/description/changelog-<version>.md    what changed, for someone who has it
```

**No `release-<version>.md`.** The GitHub release takes the changelog as its body. The
`release-*.md` files from 1.0.1 through 3.0.0 stay where they are as a record; nothing
new joins them.

State what changed. Do not state what any mod loader does anyway: Forge refusing to
start on a version mismatch is not news to anyone reading a changelog.

Copy the previous pair and edit. Keep the changelog's headings benefit-first, not
config-group-first.

- [ ] No implementation detail: no class names, no "compiles to", no mixin talk
- [ ] Measured numbers kept, they persuade without background
- [ ] Nothing references a version that was never published

## 6. Gates

The same six CI runs. `check_render.py` reads the built site, so it has to come
after the build.

```bash
cd ../..
.venv/Scripts/python.exe -m mkdocs build --strict
.venv/Scripts/python.exe docs/examples/validate.py
.venv/Scripts/python.exe docs/examples/check_claims.py
.venv/Scripts/python.exe docs/examples/key-coverage.py
.venv/Scripts/python.exe docs/examples/check_pages.py
.venv/Scripts/python.exe docs/examples/check_render.py
```

- [ ] All six clean

## 7. Commit and tag

```bash
git add -A
git commit
git tag v<version>
```

The commit and the tag stay local until the author says to publish, which is step 8.

## 8. Publish

- [ ] Push `main`, which deploys the wiki, and the tag
- [ ] GitHub release on the tag: the version as its title, the changelog as its body, the
      jar attached
- [ ] CurseForge file upload, changelog from `changelog-<version>.md`
- [ ] CurseForge: The Lost Cities set as a **required dependency** in the dependency
      field, not only in the description text

Not Modrinth. Its content rules restrict work made with AI assistance, including
icons.

## Naming

```
lostcities_devtool-<minecraft>-<version>.jar
```

`<minecraft>` names the span a jar covers, as in `1.21-1.21.1`. The loader stays out of the
name because no Minecraft version is built for two loaders. Tags are `v<version>`, one per
jar. The `1.x`, `mod-v*` and `v3.0.0-1.20.1-7.4.12` tags are older and stay as they are.
