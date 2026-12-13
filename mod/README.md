# The Lost Cities - DevTool

A companion mod for [The Lost Cities](https://www.curseforge.com/minecraft/mc-mods/the-lost-cities),
for people authoring content for it. It reports faults earlier and more accurately,
and can optionally repair behaviour traced to a bug.

It adds no blocks, no items and no generation of its own. Removing it leaves every
world it touched loadable by vanilla Lost Cities.

## Requirements

This is the Forge build. The NeoForge builds, for Minecraft 1.21, 1.21.1 and 1.21.11, are in
[../neoforge](../neoforge/README.md).

| | |
|---|---|
| Minecraft | 1.20.1 |
| Forge | 47.4.10 |
| The Lost Cities | 7.5.1 to 7.5.6, a hard dependency |

The Lost Cities version range is deliberately narrow. A mixin is bound to the shape
of the code it patches, so each target version needs its own verification pass.

**This folder targets the 7.5 line.** 7.4.12 shipped as a separate file and is frozen
at tag `v3.0.0-1.20.1-7.4.12`. Nine of the eleven mixins are identical between the lines; the two
that are not attach to code 7.5 moved into a chunk neighbourhood locking wrapper,
and no single annotation matches both shapes. The shipped key reference is generated
from the target jar, and the lines do not declare the same keys: 131 profile keys on
7.4.12, 161 on 7.5.4.

The range was established rather than assumed. Every injection point was compared by
exact descriptor, and every redirected call counted inside its target method, across
7.4.12, 7.5.1, 7.5.2, 7.5.3, 7.5.4, 7.5.5 and 7.5.6, with 7.4.12 as the control column.
7.5.1, 7.5.2 and 7.5.3 hold the same 327 classes and the same 160 profile keys. 7.5.4
adds three GUI classes and `railwayLevelOffset`. 7.5.5 changes 45 classes and adds
one. 7.5.6 changes 39 and adds 9, all chunk and highway planning, with no new key.
None of them touches anything patched here, and every Lost Cities call this mod makes
is still present in 7.5.6.

**The key reference is generated from 7.5.4, and 7.5.5 declares more than it.** The
mixins are verified on 7.5.5 and 7.5.6 and the mod runs on both, but six keys 7.5.5 added are
unknown to this build: `railwaySpacingNorthSouth` and `railwaySpacingEastWest` on the
profile, and `bridgesupport`, `bridgesupportpart`, `highwaysupport` and
`highwaysupportpart` on the world and city styles. `/lcdev key` does not describe the
first two and an export files them under the wrong section; the workshop has no plot
for the last four, so an import does not bring them in and an export does not write
them. Regenerating the reference from 7.5.5 needs the same per-version pass the
others had and has not been done.

## Configuration

`config/lostcities_devtool-common.toml`, in two groups.

| Group | Default | Rule |
|---|---|---|
| `diagnostics` | on | Only changes what is reported. Cannot alter block placement. |
| `repairs` | off | Changes what generates. A world made with one enabled will not come out the same without it. |

## What it does today

### `catchSphereFeatureErrors`

`LostCityFeature` wraps its generation call in a `catch (Exception)`, which is what
makes a mistake in a datapack survivable: the chunk fails, a line is logged, and
generation continues.

`LostCitySphereFeature` has no `try` anywhere in the class, and it reaches the same
`BuildingInfo` work through `Spheres.generateSpheres`. On `landscapeType` spheres,
cavernspheres or space, a fault that would normally be logged per chunk escapes to
vanilla's feature placer instead.

Measured on Lost Cities 7.4.12, same pack, same profile, same seed, with only the
toggle changed:

| Toggle | Faults escaping | Faults logged | Server |
|---|---|---|---|
| off | 21 | 0 | connection dropped mid-run |
| on | **0** | 338 | ran to completion |

Nothing about what generates changes. A chunk that would have failed still fails and
is left in the same partial state. Only the survivability changes.

### `detailedFaultReports`

The mod logs `Error generating chunk <x>,<z>: <message>`. Those coordinates are the
chunk being generated, which for a whole class of faults is not the chunk at fault:
a fault raised while a chunk's `BuildingInfo` is built spreads to every neighbour
that queries it, and those queries chain.

Two things are added, and nothing the mod logs is suppressed.

**The misconfiguration message is enriched at the throw**, where the building and
its chunk are known exactly:

```
Misconfiguration! Floor were generated for a building where no part condition matches!
  [building wt5:rangetest at chunk 10,8, levels 0 to 6 inclusive.
   Every chunk that queries this one fails the same way]
```

On a pack with three broken buildings, that turned 78 undifferentiated failures
across a 13 by 10 chunk area into three named faults.

**A fuller report is logged beside each caught fault**, naming the profile, world
style, city style, building, floor and cellar counts, and the whole cause chain. For
an unresolved palette character it gives the code point and Unicode name, which a
console cannot render:

```
Lost Cities generation fault
    chunk 8,14
    fault: RuntimeException: Could not find entry '?' in the palette for part 'wt7:ct_box'!
    undefined character: '?'  U+0470  CYRILLIC CAPITAL LETTER PSI
    used by part: wt7:ct_box
    the message names the part, but the fault is in a palette. Check, in this order:
      1. the part's own 'palette' or 'refpalette'
      ...
```

### `validateOnLoad`

Buildings, parts, palettes, Conditions and world styles are checked when datapacks
load and on every `/reload`, and what will fail is reported once, with a file name and
a line number:

```
Lost Cities asset check: 6 errors, 2 warnings
  ERROR  wt5:lostcities/buildings/prectest.json:10  levels [3] match no part
         Levels run -0 to 3 INCLUSIVE, so 'maxfloors': 3 is a 4-storey building.
         Generation throws 'Misconfiguration! ...', and every chunk that queries
         this one fails the same way
  ERROR  wt5:lostcities/palettes/test.json:72  'loot': "minecraft:chests/simple_dungeon"
         looks like an ID, but 'loot' names a Condition
  WARN   wt5:lostcities/buildings/rangetest.json:13  range "0,2,9" has more than two numbers
         The mod reads the first two and discards the rest, silently
```

The mod finds these during generation instead, one chunk at a time, often thousands
of times over and with the coordinates of a chunk that merely asked about the one at
fault.

Checked, all decidable from a single file:

| Rule | Otherwise found as |
|---|---|
| Level coverage against the declared bounds, or against every height the profile could roll | `Misconfiguration! Floor were generated...` on every affected chunk |
| `inpart` and `belowpart` in a building's `parts` | Silence. Neither key can ever match there |
| A `range` that does not parse, or carries a third number | A throw, or a floor range that is not the one written |
| `loot` or `mob` holding an ID rather than a Condition name | `Error getting resource ...`, after placement, leaving invisible chests |
| A `char` longer than one code unit, or starting above U+FFFF | Silence, or a smeared layer |
| A `block` value that is not a legal block id, such as a 1.12 `@meta` suffix | The whole palette throws while being built, so every character in the file stops resolving. Lost Cities ships one, `bricks_desert_redsand.json`, on 7.4.12 and still on 7.5.4 |
| A weighted list that misses or overruns its 128 slots | `Not enough blocks in the random list`, or entries that never appear |
| A `slices` layer that is not `xsize * zsize` characters | `String index out of range`, or a silent shift |
| A Condition entry with a negative factor, factors totalling zero, or a key that is none of the thirteen tests | Silence. `/lcdev condition` shows shares nobody meant, or an entry that can never be chosen |
| A Condition entry with a missing or unreadable `factor` or `value` | The server refuses to start, with Minecraft naming the file. Reported on `/reload`, before the restart that would fail |
| A monorail part written as a list | Silence. Lost Cities reads it as no value and uses its own `monorails_both`, `monorails_vertical` or `monorails_station` |

Nothing is prevented from loading. The check reports and steps aside.

A building does not have to declare floor bounds. Conditions written as `top: true`
and `top: false` cover every level at any height, which is what the mod's own content
does, so where bounds are absent the check tests every height the profile could roll
rather than demanding a declaration.

### `acceptCommentsAndTrailingCommas`

Lost Cities asset files may carry comments and trailing commas:

```json
// the marker tower at the city centre
/* pinned at relative 0,0 so it lands on the city's own chunk */
{
  "filler": "#",
  "parts": [
    { "part": "wt7:origin" },
  ],
}
```

Without this, the same file stops the server starting with
`MalformedJsonException: Expected name at line 17 column 2`.

This is a **subset of JSON5**, not the whole of it. Unquoted keys and single quotes
are not accepted, because they change what a valid file looks like without solving a
problem an author has.

**Scoped by path.** Only files under `data/<namespace>/lostcities/` are affected. The
hook is the one place where a datapack registry's files are listed together with the
location each came from, so Lost Cities assets can be told apart from everything
else. No other mod's files, and none of Minecraft's own, are touched.

Comments and trailing commas are replaced with spaces rather than deleted, so every
remaining character keeps its original offset. Line numbers reported by the asset
check, and by any parse error, still point at the right line of the file as written.

!!! note
    A pack that uses comments will not load for anyone without this mod.

### `acceptJson5Extension`

A Lost Cities asset or profile may be named `.json5`, which is what makes an editor
stop underlining it.

Nothing in Minecraft or in Lost Cities reads such a file. Datapack assets are listed
with a filter on `.json` and their id is then derived by stripping exactly five
characters, so `buildings/tower.json5` is either invisible or registered as
`buildings/tower.j`, which is a legal resource path and therefore does not even throw.
Profiles are filtered on `.json` too, by `File.listFiles`.

So the file is presented to both loaders under its `.json` name, and read with
comments and trailing commas allowed whatever `acceptCommentsAndTrailingCommas` says.
Nothing else needs patching, because the id is then derived from a name that is
already correct.

| Covered | Not covered |
|---|---|
| `data/<namespace>/lostcities/**` | `pack.mcmeta`, which vanilla reads before any of this |
| `config/lostcities/profiles/*` | Every other mod's files, and Minecraft's own |

**Where both names exist the `.json5` wins.** Lost Cities rewrites every profile it
ships as `.json` on each launch, so the opposite rule would make overriding one
impossible.

### `warnOnJson5Override`

A shadowed file is reported at load and once in chat to any operator joining:

```
Lost Cities JSON5: 1 file is shadowing a .json of the same name
  wt9:lostcities/buildings/shadowed.json5  wins over  wt9:lostcities/buildings/shadowed.json
  The .json is not read. Delete it, or delete the .json5, so an edit lands where you expect.
```

The two files sit next to each other in an editor looking interchangeable, and only
one is read, so an edit to the wrong one changes nothing and gives no sign of why. It
is not an error and nothing is prevented. Set this to `false` if you keep both on
purpose.

Measured on `wiki-test9`, same seed, same pack, with only the toggle changed:

| `acceptJson5Extension` | `.json5`-only building | Shadowed pair | `.json` part reference into a `.json5` |
|---|---|---|---|
| on | 512 blocks | diamond, 512 blocks, no emerald | 512 blocks |
| off | 0 | 0 of either | 0, and 533 chunks log `Error getting resource` |

## Repairs

Every setting under `repairs` changes what generates and defaults to **off**. A world
made with one enabled will not come out the same without it.

### `fixBelowPart`

`belowpart` is compiled into a predicate that reads the **current** part, which is
byte for byte what `inpart` compiles to, so the two keys are the same test. The value
it needs is already passed in and stored in a field with no accessor, so only the
read is wrong.

| Repair | A two-level building gated on `belowpart` |
|---|---|
| off | gold on both levels, 1504 blocks, no diamond |
| on | gold on level 0, diamond on level 1, 752 blocks each |

A building gated on `belowpart` currently fails every chunk it stands in and takes
its neighbours with it, so this can only turn a failing building into a working one.
`inpart` is left alone: it reads the current part, which is what its name says.

### `fixFullStreetShape`

The street type is picked with `nextInt(0, StreetType.values().length - 2)`. The
bound is exclusive and the enum holds NORMAL, FULL and PARK, so the expression is
`nextInt(0, 1)` and only NORMAL is ever chosen. PARK has its own branch, so the
subtraction was meant to exclude PARK and removes FULL as well by being one too
large.

The same expression appears twice, in `BuildingInfo` and in
`LostCityTerrainFeature.generateStreet`. The second re-rolls and overwrites the
stored value before switching on it, so both are patched.

Verified on the same seed and the same chunk, with the toggle as the only change:

| Repair | A custom `full` street part |
|---|---|
| off | 0 blocks placed, and every chunk reports `street type: NORMAL` |
| on | 256 blocks, one full layer, and chunks report `street type: FULL` |

### `rightClickCyclesProfilesBack`

Right-click on the profile button on the Cities screen steps **backwards**.

Left-click cycles forward and wraps, so reaching the entry just before the current
one means clicking through the whole list. The button is a plain vanilla `Button`,
and `AbstractButton.mouseClicked` accepts button 0 only, so a right-click on it
currently does nothing at all.

The order is the forward cycle's own, read from `LostCitySetup.toggleProfile`:

| | |
|---|---|
| Which profiles appear | every entry of `STANDARD_PROFILES` whose `isPublic()` is true, which is the default unless a profile's own JSON sets `"public": false` |
| The order | `default` pinned first, then `String.compareTo` on the key. Code point order, so a digit sorts before an uppercase letter and an uppercase letter before a lowercase one |
| The disabled state | sits between the last profile and the first, so going back from disabled reaches the last profile |

Client only, changes no generation, on by default.

## The workshop

A dimension the mod adds, laid out as a catalogue: one plot for every shape a pack
can hold, generated from the codec keys the target version declares. 146 rows,
chunk aligned, each floor marked in its own colour, including every multibuilding
footprint up to the 10x10 that the default `multisettings.areasize` allows.

A pack may widen that area and ship a larger footprint, and packs do. Two ways to
get a plot for one:

| | |
|---|---|
| Import a pack that holds it | The footprint is added as the import walks it |
| `/lcdev workshop grow multibuilding/<w>x<h> <plots>` | Names it directly, for building one by hand before any pack contains it |

Either way the row is appended after the generated ones and recorded in the world,
so the next build puts it back in the same place. Appended rather than sorted: a row
inserted ahead of an existing one would move its band and strand whatever is built
there. Anything past 64 chunks is refused, since at that size it is a typo rather
than a building, and one row will not cover more than 4096 chunks counting plots
times footprint.

A row keeps its band whether or not it holds plots, which is what stops growing one
moving anything already built. Nothing is painted for a row with no plots, so build
time and world size do not pay for the space: the shipped catalogue lays out 388
plots over 496 chunks, and `/lcdev workshop build` reports all three numbers.

!!! warning "Upgrading from 1.x moves an existing workshop"

    Rows used to take no room until they held plots, so growing one pushed every row
    after it. Plot positions are written into the world when something is pasted onto
    them and never written down again, which left those builds at coordinates that now
    belong to a different plot.

    **Export before upgrading, import after.** The export is the only record of what
    was on a plot that survives the move.

```
/lcdev workshop build     lay the catalogue out
/lcdev workshop go        travel there
/lcdev workshop leave     go back where you ran `go`
/lcdev export mypack      compile it into a datapack and a profile
/lcdev import <style>     paste a loaded pack back in to edit it
```

Both directions are held against each other by `mod/tools/check-roundtrip.py`:
export, import, export again has to be byte for byte the same pack, and every plot
has to hold the blocks it held before the export. That gate is what stops the two
halves drifting apart, since either one alone can look correct while disagreeing
with the other.

Each plot carries a settings file under `<world>/lostcitiesdevtool/plots/`, written
as JSON5 with the schema's own help text as a comment above each key. The same text
is what tab completion shows, so a settings file, the command that writes it and the
documentation cannot disagree.

Every `/lcdev` command requires permission level 2. The full reference, including
what `dx`, `dz` and `level` mean, is
[The DevTool Commands](https://rinkydinkynooble.github.io/the-lost-cities-wiki/tooling/lcdev/).

## Commands

### `/lcdev in <asset> char <c>` and `/lcdev in <asset> block <id>`

The same two questions, asked of a **named** palette, part or building instead of
the chunk underfoot.

```
/lcdev in j5:demo char G
character 'G'  U+0047 in j5:demo
palette: Block{minecraft:gold_block}
```

`<asset>` tab completes over every palette, part and building that carries one. It
works from anywhere: outside a city, in a dimension with no Lost Cities profile, or
before a single chunk of the pack has generated. That is the state an author is
actually in while editing, and it is the one state the chunk based forms cannot
answer from.

The asset comes **before** the character in the command, not after, so the greedy
argument is the last node of every branch and no literal can be swallowed.

A part or building appears here whether it carries a palette inline or points at one
with `refpalette`, because what is wanted is the palette that part actually sees.

### `/lcdev report block <block id>`

The reverse lookup: which palette characters produce this block, here.

```
characters mapping to minecraft:gold_block in chunk 10,8
'G'  U+0047: always
'y'  U+0079: one of 3 in a weighted list
```

Reading a palette forwards answers "what is this character". Standing in front of a
block and asking which character placed it is the question an author actually has,
and no forward reading answers it, because the merged palette is assembled in memory
from up to three sources. More than one character can map to the same block, and a
weighted list can hold it among others, so every match is reported.

### `/lcdev report [character]`

Reports what the generator decided for the chunk the caller is standing in, and
optionally what a palette character resolves to there.

```
chunk 10,8   block 160,128
profile: wtseven
world style: wt7:test
is city: true
city level: 4
city style: wt7:test
building: wt7:rangetest
floors: 6, cellars 0   levels 0 to 6 inclusive
level 0: wt7:rt_gold
level 1: wt7:rt_gold
level 2: wt7:rt_gold
level 3: wt7:rt_diamond
level 4: wt7:rt_diamond
level 5: wt7:rt_diamond
level 6: wt7:rt_diamond
character 'G'  U+0047
resolves to: Block{minecraft:gold_block}
```

Both the bare `char` and the bare `block` form report the chunk **and** every named
asset that defines the character:

```
character 'D'  U+0044
here: Block{minecraft:dirt}
building j5:gold: Block{minecraft:diamond_block}
palette j5:demo: Block{minecraft:diamond_block}
palette lostcities:common: Block{minecraft:dirt}
part j5:p_diamond: Block{minecraft:diamond_block}
incomplete: 1 asset could not be built and were not searched
  palette lostcities:bricks_desert_redsand: RuntimeException: Error getting resource
```

The chunk is one answer out of many, and where no city generated it is not an answer
at all. Reporting only the chunk is how `D` reads as dirt while the author's own
palette says diamond.

**An answer assembled from part of the assets is named as such.** Every asset is
built on its own rather than through `AssetRegistries.loadAll`, which has no guard
and stops at the first asset that throws, leaving every asset after it unbuilt. One
unreadable file therefore costs its own line rather than the whole answer.

Two things there are not available any other way.

**The part chosen for each level.** That is the direct answer to a coverage
question, and to any question about which condition won. The listing above shows
`range: "0,2,9"` covering levels 0 to 2, which is the third number being discarded.

**What a character resolves to after the merge.** A palette is merged from the
style, then the building, then the part, and the result is written nowhere. For an
unresolved character the report says so, rather than waiting for the chunk to fail:

```
character 'Ѱ'  U+0470
resolves to: NOTHING. Generation would fail this chunk with 'Could not find entry'
check: the part's palette, then the building's, then the style's, and whether it
is a frompalette alias in a cycle
```

### How this differs from the mod's own commands

| Command | Needs `editMode` | Output | Answers |
|---|---|---|---|
| `/lostcities debug` | no | server console only | The generator's decisions for a chunk: profile, building, floor and cellar counts, city level, street type, ruin height, highway and rail data |
| `/lostcities listparts` | **yes** | chat | Which parts exist in the editor session |
| `/lostcities locatepart` | **yes** | chat | Where a named part was placed |
| `/lcdev report` | no | chat | The above, plus the part chosen for **each level**, plus what a character resolves to after the palette merge, plus the reverse lookup |

Two practical differences. `listparts` and `locatepart` need a world created with
`editMode: true`, so they are unavailable in any world not set up for the editor,
including one that is merely misbehaving. And `debug` writes to the server console,
so on a dedicated server the person asking cannot read the answer.

What no existing command reports at all is the part chosen per level, and the merged
palette. Those are the two things assembled in memory and written nowhere.

If the chunk itself cannot be described, because its selection stage is what throws,
the command says that too. It is the answer to the question.

## Only in the 7.5 file

Added from 3.3.0-7.5 on. The NeoForge builds do not have these yet. The full reference is
[Building From a Console or a Script](https://rinkydinkynooble.github.io/the-lost-cities-wiki/tooling/scripting/)
and [Turning, Reskinning and Varying a Building](https://rinkydinkynooble.github.io/the-lost-cities-wiki/tooling/variants/).

### `/lcdev schem place <file>`

Puts a building on the plot underfoot from a Sponge schematic (`.schem`), a structure
block's `.nbt` or a text building (`.json`). Nothing else has to be installed.

| Question | Answer |
|---|---|
| Larger than the plot | Refused, with the row that fits it |
| Smaller than the plot | Centred. `corner` puts it on the plot's corner |
| What stood there | Saved as a schematic, then cleared. `keep` pastes over it |
| A block the game does not have | Refused by name. `missing` places the rest |
| Stairs, panes, fences | Keep the state the file gave them |
| Chests, spawners, command blocks | Keep their data. A command block arrives unable to fire |

`/lcdev schem save` writes a plot back out as a schematic.

### `/lcdev look`

Writes a plot, or any box of the world, as pictures and as text.

| File | Shows |
|---|---|
| `sheet.png` | The four sides and the top on one image |
| `plans.png` | A floor plan of every level, taken from under its ceiling |
| `blocks.json` | Every block as text, with its state and its data |

### `/lcdev diff`

| Command | Compares |
|---|---|
| `/lcdev diff` | The plot with how it was last imported or pasted |
| `/lcdev diff tower.schem` | The plot with a file |
| `/lcdev diff tower.schem x y z` | Any box of any dimension with a file |

Each cell says what it was, what it is and which properties differ. A door left open or a
chest somebody looked in is marked as use. `/lcdev export` writes the same list as
`changes.json` beside the pack, and `/lcdev note <text>` leaves words on a block that
travel with the build.

### `/lcdev verify`

Reads a square of generated chunks and reports how many chose each building, which
buildings none chose, a copy of each at every height it came in, and each chunk that
failed with its reason. On a test pack: 408 city chunks, 327 with a building, and for a
part with an undefined character 11 failures, each naming the character and the part.
289 chunks took 5 seconds.

### From a console or a script

| Command | Does |
|---|---|
| `/lcdev at building/1x1/0 lcdev schem place tower.schem` | Runs a command on a named plot |
| `/lcdev json lcdev export mypack` | Answers as one line of JSON |
| `/lcdev script build.txt` | Runs a file of commands |

`agent/lcdev.py` drives a server from a shell: start it, run commands, install an exported
pack, restart, and report what generated.

### Turning and reskinning

Keys in a pack's own files. Without the DevTool the pack still loads, with every building
as written.

| Key | Does |
|---|---|
| `rotations` | Each placed copy takes one of the listed turns. Every block turns, modded ones and command blocks too |
| `skins` | Each copy wears one look: a palette, a block for block map, or both |
| `connections` | Panes, fences, walls and stairs keep the written shape, or join the building next door |
| `skinrules` | A city style swaps blocks for chosen buildings, floors or biomes |
| `selection` | No two side by side buildings the same. Measured: 0 pairs of 83, against 14 of 95 without it |

The first three also apply to scattered buildings. One beside a highway keeps facing the road.

## Where files live

Pack files stay where they already are: the world's `datapacks` folder, a global datapack
loader, or `kubejs/data`. Everything but the Lost Cities menu fixes runs on the server, so
a client without the mod can join. The machine that loads a pack with comments, trailing
commas or `.json5` files does need it: Lost Cities alone cannot read them.

An import shows what the pack's `license.txt` says about reuse, and an export carries it
into the new pack, one heading per namespace.

Three example datapacks that build the same small city are in
[docs/examples/json5-test](../docs/examples/json5-test).

## Building

```bash
./gradlew build
```

The jar lands in `build/libs/` as `lostcities_devtool-<minecraft>-<version>.jar`.
`libs/lostcities-1.20-7.5.6.jar` (from `testrig/downloads`) is compile-only and is not bundled; check with
`unzip -l`, which should list no `mcjty/` entries.

**This cannot be built by CI.** Every mixin targets a Lost Cities class, so the build
needs McJty's jar on the compile classpath, and that jar is not ours to redistribute.
It is gitignored, so a runner checking out this repository does not have it. Releases
are therefore built locally.

[CurseMaven](https://cursemaven.com) resolves CurseForge files as Gradle dependencies
by project and file id. Declaring the dependency that way redistributes nothing, lets
CI build the mod, and removes the manual step from a fresh clone.

## Testing

Acceptance tests run on the wiki's headless server rig, which boots a real server,
force loads a grid and reads the world back over RCON. Each one wipes the world
first and removes the jar afterwards, so the rig's baseline stays what the wiki's
published results were produced on.

| Check | What has to hold |
|---|---|
| `mod/tools/check-rig.py` | `testrig/rig.py` answers `list` and `doctor`, the checks' version comes from `"checks"` in `versions.json`, and an install replaces another Lost Cities jar left in the rig with that version's. No server, seconds |
| `mod/tools/check-validator.py` | Every asset-check rule says the right thing, says nothing about a sound asset, and never throws on a malformed one; a range is read the way Lost Cities splits it, every height between a building's bounds is checked, and a level test of the wrong type is reported. No server, under a second |
| `mod/tools/check-mixin-targets.py` | Every mixin injection point resolves in every supported Lost Cities version, by exact descriptor and by call count inside its target method. Counting is the point: two injections are `@ModifyArg` on the only `nextInt(int, int)` call in a method, and a second call would attach the fix to the wrong argument without any error. 7.4.12 is the control column. No server, seconds |
| `mod/tools/check-mixin-applied.py` | Every server side mixin reached its target on a running server. `check-mixin-targets` says an injection point exists in a jar; this says the mixin got to it. Boots twice, on a spheres landscape and on an ordinary city, because a spheres world never loads `LostCityTerrainFeature` and a city world never loads `LostCitySphereFeature` |
| `mod/tools/check-layout.py` | Growing a row moves no plot that already existed, no two plots overlap, and no floor is repainted under a build. No server, about a second |
| `mod/tools/check-core.py` | `core/` compiles on its own against Gson, jsr305 and slf4j-api, so a port can move it unchanged. Red with a Minecraft import or an import from another package of the mod. No server, about a second |
| `mod/tools/check-tags.py` | A keep-list drops what it does not name and a drop-list keeps what it does not name, over sixteen cases. No server, about a second |
| `mod/tools/check-licence-text.py` | A licence is cut to three lines with its blank lines and centring stripped, a paragraph-long one is cut to the chat width, and a pack carrying another pack's statement passes it through rather than wrapping it again. No server, about a second |
| `mod/tools/check-profile-order.py` | The Cities screen's profile cycle runs one order in both directions and a step back undoes a step forward from every state, and both lists come out of one builder. No server, about a second; the buttons themselves need a client |
| `mod/tools/check-workshop.py` | The dimension exists, the catalogue lays out without two touching plots sharing a colour, and every plot's settings file round trips through `/lcdev plot` |
| `mod/tools/check-export.py` | The compiler writes a pack, and that pack, installed as a datapack, generates a city with the workshop's blocks in it |
| `mod/tools/check-export-plot.py` | `export <name> plot` writes the plot you stand on and its palette, leaves the neighbouring plot out, writes nothing that claims to be a world, and takes its flags in either order |
| `mod/tools/check-import.py` | Lost Cities' own pack imports: 49 assets onto 49 plots, and what lands has the settings to export again. It was 42 until the import began following profiles: the shipped `largecities` profile names a city style no world style does |
| `mod/tools/check-import-fidelity.py` | A band naming two parts comes in showing both, a palette `tag` reaches the block, a layer written as two rows of 128 lands cell for cell, a block Lost Cities cannot read is reported once, and a city style inheritance loop is refused rather than recursed into |
| `mod/tools/check-import-profile.py` | A city style named only by a profile's `cityStyleAlternative` imports, an export keeps it off the world style's list and points the profile it writes at it, an alternative below an unreachable threshold imports with a warning, and two profiles naming different alternatives leave one alternative with its own threshold |
| `mod/tools/check-version-and-grow.py` | Every version shown names which version it is, the registry records the running Lost Cities beside the catalogue's own, a footprint past the catalogue can be grown by hand with nothing imported, and the row counts written in the docs match what ships |
| `mod/tools/check-multibuilding-size.py` | A footprint past the generated catalogue gets a row in either dimension, no plot that existed before the import moves, the rows come back at the same coordinates after a restart, a footprint past the sanity ceiling is refused, and a generated row named in `extraRows` is not kept twice |
| `mod/tools/check-suggest-speed.py` | A suggestion provider stays inside a 50 ms budget with 911 assets loaded, and the cache behind it notices a `/reload` |
| `mod/tools/check-loud-output.py` | A lookup that matches everything answers in a few lines rather than hundreds |
| `mod/tools/check-import-twice.py` | Importing a second city reports the first one's plots rather than hiding them, an unconfirmed clear removes nothing, and a confirmed one backs up before it empties |
| `mod/tools/check-part-reuse.py` | Levels of one building that drew the same blocks share a part file, and the building keeps one entry per level |
| `mod/tools/check-tag-export.py` | A chest built in the workshop exports carrying its inventory, `tagkeys` decides which keys reach the pack, and `notags` drops all of them without dropping the blocks |
| `mod/tools/check-conversions.py` | A placeholder block converts differently per plot, per chunk and per level, the narrower scope winning and adding to the wider rather than replacing it |
| `mod/tools/check-sync.py` | A settings file written outside the game is read without syncing, and `workshop sync` lays out the plot one names that the catalogue does not have, makes the row for a footprint written by hand, stops at the grow command's area cap, reports a key no plot uses at any depth but not the front desk's `profile` block, reports a scope key nothing can address, and changes nothing when there is nothing to do |
| `mod/tools/check-licence.py` | A licence at `data/<namespace>/lostcities/license.txt` and one at the uppercase root of a folder pack are both found, an oversized one is capped at 64 KB, a namespace stating nothing is reported as nothing found rather than as all rights reserved, and an export carries what was found while `export plot` carries only that plot's |
| `mod/tools/check-cmd-report.py` | `report` names the profile, its description and the world style of a chunk that really generated, and every level of a building names the part chosen for it; `key` carries the mod's own comment and the correction where that comment is wrong; `char` and `block` answer as inverses over one chunk's compiled palette, and `in` narrows the same question to one asset |
| `mod/tools/check-palette-pool.py` | Two buildings of 70 distinct blocks each export together, reaching past the 120 characters the pool used to hold; every character handed out is one a slice row can carry, checked by rules written from what Lost Cities does with a character rather than by asking the mod; the parts' own palettes are read out of the written pack rather than out of the ledger; the pack is installed as a datapack and imported back with both buildings compared block for block; and a ledger giving one character to two cells is refused |
| `mod/tools/check-cmd-plot.py` | A building plot offers `floors` and a street plot offers `height`, because the codecs behind them differ; `resolve` folds the plot, its levels, the chunk and that chunk's levels in that order; a key the plot lacks, a value of the wrong type, a chunk outside the plot and standing off one are each refused with what would work; outside the workshop every plot command refuses and changes nothing; and a file edited by hand survives the next `set` |
| `mod/tools/check-cmd-mark.py` | All six block-level marks reach the exported palette on the entry for the position they were placed at, and a marked block letters apart from the same block unmarked |
| `mod/tools/check-cmd-workshop.py` | `rows` counts the catalogue and names its three row classes, `here` states the rule for the class under you and counts a grown row by what it lays out, `go` and `leave` both say a player is what they are missing rather than failing quietly, `grow` refuses a single-only row in the format's own terms, rows only get longer, and building twice leaves the same layout |
| `mod/tools/check-config.py` | A config toggle changes what the mod does, in both directions. `fixFullStreetShape` off draws none of the `full` street shape and on draws 760 of it, which is the first time a repair's code has run under a check; `validateOnLoad` reports a building, a Condition and a monorail list at load and an unloadable Condition on `/reload`, or stays silent; a commented asset loads or stops the server starting; Lost Cities generates from a `.json5` world style or does not; a fresh config file's comments state the real defaults; and between two packs the later one wins whatever the extension |
| `mod/tools/check-cmd-io.py` | A command block pasted from somebody else's pack arrives with `auto` cleared and only `run` arms it, `import` lists what is loaded and names an unknown style back, `export` refuses to overwrite without `-f`, refuses a name that climbs out of the exports folder with nothing deleted, and refuses a settings value it cannot read by plot and key |
| `mod/tools/check-clear.py` | A confirmed clear leaves no block standing, including above what the settings describe, and two packs that call a building the same thing do not stop the backup |
| `mod/tools/check-roundtrip.py` | Export, import, export again is **byte for byte the same pack**, and every plot holds the blocks it held before the export. Over every row class, both orientations of a multibuilding, block states with properties, both non-default palette placements, json5 output, the raw escape hatch, and two plots asking for one asset name |

```bash
python mod/tools/check-roundtrip.py
```

The round trip is the one that stops the two halves drifting apart. The other three
can each pass while the exporter and the importer disagree about the format, because
both were written from the same reading of it.

`RELEASING.md` lists every check and runs them in order.

### Tools that are not checks

| File | What it does |
|---|---|
| `mod/tools/make-stress-pack.py` | Writes a pack whose one building holds 158 distinct block states, 40 of them lettered past the 120 characters the pool used to hold, then generates a city from it and requires the blocks with those characters to be standing in it. Leaves the pack in `mod/build/stress-pack/` |
| `mod/tools/palettechars.py` | What a palette character may be, judged from what Lost Cities does with one. Shared by the two above so a rule cannot be fixed in one and not the other |
| `mod/tools/extract-catalogue.py`, `mod/tools/extract-profile-keys.py` | Read the target version's own jar rather than restating it here |

## Licence

[0BSD](LICENSE.txt). No rights reserved, no attribution required.

Not affiliated with or endorsed by McJty.
