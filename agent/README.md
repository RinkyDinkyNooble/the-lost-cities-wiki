# Building for Lost Cities from a program

For a script, or any program, that has a shell and no game window. `lcdev.py` drives a
Forge 1.20.1 server that has Lost Cities and the DevTool on it: build on a plot,
look at it, export it as a pack, generate a city from the pack, and look at what
generated. Every number on this page was measured on Lost Cities 7.5.6.

## What it needs

| Thing | Detail |
|---|---|
| A server folder | An installed Forge 1.20.1 server with Lost Cities and the DevTool in `mods/` |
| RCON | `enable-rcon=true` and `rcon.password=<anything>` in `server.properties` |
| Java 17 | On the path, or named with `--java` or `LCDEV_JAVA` |
| Python 3 | Standard library only. `lcdev.py` is one file and can be copied anywhere |

```
python lcdev.py --server <server folder> <verb> ...
```

`--server` can be left off when `LCDEV_SERVER` is set.

| Option | Environment | Does |
|---|---|---|
| `--server <folder>` | `LCDEV_SERVER` | The server's folder |
| `--java <path>` | `LCDEV_JAVA` | The Java 17 to start it with |
| `--port <n>` | `LCDEV_PORT` | The game port. `start` writes it into `server.properties` |
| `--rcon-port <n>` | `LCDEV_RCON_PORT` | The RCON port, written the same way. Give it on every call, or let the file `start` wrote answer for it |

Two servers on one machine both want 25565 and 25575. Give the second one its
own pair here and nothing has to be edited by hand.

## Verbs

| Verb | Does |
|---|---|
| `start` | Starts the server and waits until it answers. About 20 seconds. Refuses when another program holds the game port or the RCON port, and names the port |
| `stop` | Stops it and waits until the world is let go |
| `status` | `{"ok": true, "running": true}` |
| `cmd <command ...>` | Runs any command, without the slash, and prints its reply |
| `at <plot> <command ...>` | Runs it standing on a named plot of the workshop |
| `install <pack>` | Puts an exported pack where the next start generates it. Server stopped |
| `uninstall` | Puts the Lost Cities config back as it was before the first `install` |
| `verify <pack> [radius] [words]` | `stop`, `install`, `start`, then reports what generated |
| `survey <dimension> [radius] [words]` | The same report for a pack that is already in place, in any dimension Lost Cities generates. Nothing is stopped, installed or restarted |

Every verb prints one JSON object on one line and exits 0 when it worked and 1 when
it did not. Read `ok`, not the exit code alone, when a reply is piped.

### From Python

`lcdev.py` imports as a module. `lcdev.Server(folder, java)` has `start()`,
`stop()`, `run(command)`, `install(pack)` and `uninstall()`. Each returns the
object the verb prints, and raises `lcdev.Refused` where the verb would exit 1
with a reason of its own.

### Two callers, one server

Nothing here stops two programs driving one server at once. A single command is
whole, but a loop is many commands, and a second caller's `stop` or `verify` lands
in the middle of the first one's. Take a lock of your own round a loop.

### What needs a restart, and what does not

| Work | Restart |
|---|---|
| Building on a plot, `look`, `diff`, `schem`, `script`, `note`, `export` | No. `start` once and leave the server up: each is one command, a second or two |
| `survey`, and `look` at a generated copy | No |
| A pack that changed on disk: `verify`, or anything that should generate from new files | Yes. Lost Cities reads its buildings as the server starts and has no way to read them again. About 20 seconds here, 30 with nine mods |

So a check of a file against the world (`schem place`, `look`, `diff`) costs
seconds on a server that is already up. Only a changed pack costs a start.
Reported from a server left up for a whole session: one second to place and
read back 600 blocks, and one second for 1,200 blocks of 154 kinds.

A server left up cannot share its folder with anything that deletes the world.
A generation test that starts from a fresh `world/` each run needs a server
folder of its own, with its own ports.

## The reply

```
{"ok": true, "command": "...", "result": 1, "data": {}, "findings": [],
 "failures": [], "warnings": [], "facts": [], "text": []}
```

| Field | Holds | Use it for |
|---|---|---|
| `ok` | `true` when the command's result was above 0 and nothing failed | Whether to go on |
| `data` | The answer as numbers, lists and paths | Everything a program reads |
| `failures` | `{subject, where, fix}` each | Why it was refused, and what to change |
| `findings` | `{severity, file, namespace, line, message, fix}` each | Faults in a pack, from `export` or `lcdev findings`. The load check reads every pack, Lost Cities' own included: `lcdev findings <namespace>` keeps one pack's |
| `warnings` | Sentences | Things that exported but will not do what was meant |
| `text` | Every line as the console shows it | Reading by eye. Do not parse it |

When `ok` is false, `failures` says why. A refusal by the game itself, such as a
command that does not parse or a number past a limit, has its text as the
`subject` and no `fix`.

A refusal the driver makes itself (no server, a held port, a command too long)
has only `ok` and `failures`, with the whole reason in `subject`.

## The loop

| Step | Command | Check in the reply |
|---|---|---|
| 1 | `start` | `ok` |
| 2 | `cmd lcdev workshop build` | Lays the plots out. Safe to repeat |
| 3 | Build on a plot, one of the three ways below | `data.placed` |
| 4 | `at <plot> lcdev look` | `data.counts`, then read `data.images.sheet` |
| 5 | Set the plot's and the pack's settings | See "Settings an export needs" |
| 6 | `cmd lcdev export <pack> -f` | `ok`, `data.buildings`, `warnings`, `findings` |
| 7 | `verify <pack> 8` | `ok`, `data.faults`, `data.neverChosen`, the building's `chunks` |
| 8 | `cmd execute in lostcities:lostcity run <sample.look>` | The generated building, as counts and pictures |
| 9 | Compare step 8 with step 4, change the build, go to 3 | |

Step 7 restarts the server. Lost Cities reads buildings when the server starts and
never again, so nothing exported shows up in a city before that.

## Plots

The workshop is a dimension of empty plots, one row for each kind of thing Lost
Cities builds. `cmd lcdev workshop rows` lists the rows with how many plots each
has. A plot is named `<row>/<index>`.

| Plot | Is |
|---|---|
| `building/1x1/0` | The first one chunk building. 16 by 16 |
| `multibuilding/2x1/0` | A building two chunks wide. This row is empty until `cmd lcdev workshop grow multibuilding/2x1 1` |
| `street/all/0` | A street part |
| `core` | The front desk, which holds the settings of the pack as a whole |

`at <plot> lcdev workshop here` describes a plot: `data.plot.origin`, `sizeX`,
`sizeZ`, `height` (0 when empty) and `levels`.

### Plot coordinates

`at` runs the command at the plot's north west corner, on the first layer a
building occupies. From there:

| Axis | Direction | Range on a 1x1 plot |
|---|---|---|
| `~x` | East | 0 to 15 |
| `~y` | Up | 0 is the building's lowest layer |
| `~z` | South | 0 to 15 |

So `at building/1x1/0 fill ~ ~ ~ ~15 ~ ~15 minecraft:stone_bricks` is a floor
slab over the whole plot, whatever the plot's real coordinates are.

### Levels of six

Lost Cities stacks a building in levels six blocks tall and draws one part on each.

| Built height | Levels | `floors` as set by `schem place` |
|---|---|---|
| 1 to 6 | 1 | 0 |
| 7 to 12 | 2 | 1 |
| 21 | 4, the last 3 high | 3 |

`floors` counts the levels above the ground level, so it is the levels less one.
A height that is not a multiple of six is fine: the last level is part filled and
generates as built.

**Do not use `tops` for a roof.** A `tops` entry is an alternative for the highest
level, not something placed above it, and Lost Cities draws one part on a level.
Measured: a townhouse of three storeys with its roof set as a top of 3 generated
with three storeys and no roof. With the roof as a fourth level it generated whole.

## Three ways to build

| Way | Command | Good for |
|---|---|---|
| Vanilla commands | `at <plot> fill ...`, `at <plot> setblock ...` | A few boxes |
| A file of commands | `at <plot> lcdev script <file>` | Many commands. One a line, in plot coordinates, from `config/lostcitiesdevtool/scripts/`. Stops at the first line that fails and names it. A script may run a script, 8 deep |
| A text building | `at <plot> lcdev schem place <file>` | A whole building written as rows of characters. Also takes `.schem` and `.nbt` from `config/lostcitiesdevtool/schematics/` |

A command sent by `cmd` or `at` is refused over 1,400 bytes. Put longer work in a
script or a text building; a file has no limit.

`schem place` saves what stood on the plot to `backups/plots/`, clears it, puts the
file down centred, and sets the plot's `floors` and `cellars` to the height it
placed. `data.settings` in the reply is what it set.

| Word after the file | Does |
|---|---|
| `corner` | Puts it on the plot's origin and not in the middle |
| `keep` | Pastes over what stands there |
| `missing` | Places the rest when the file names a block the game does not have |
| `cellars=<n>` | Makes the lowest `n` levels cellars |

`cmd lcdev schem info <file>` reads a file without placing it: `size`, `height`,
`levels`, `blocks`, the `row` it fits, and `unknown` blocks.

## A text building

```json
{
  "format": "lcdev-building",
  "palette": {
    "#": "minecraft:bricks",
    "g": "minecraft:glass_pane[east=true,west=true]",
    "c": {"block": "minecraft:chest[facing=north]", "nbt": "{LootTable:\"minecraft:chests/simple_dungeon\"}"}
  },
  "layers": [
    ["####", "#..#", "#c.#", "####"],
    ["#gg#", "#..#", "#..#", "#gg#"],
    1
  ]
}
```

| Rule | Detail |
|---|---|
| Layers | Bottom first |
| Rows in a layer | North to south, so a layer reads as a floor plan with north at the top |
| Characters in a row | West to east |
| A character the palette does not have | Air. `.` by habit |
| A layer written as a number | That layer again, counted from 0. `1` above repeats the windows |
| A block | The text a command takes, block states in brackets |
| A row one character short | Refused, with its layer and row. Nothing shifts |
| Smaller than the plot | Centred |
| Larger than the plot | Refused, with the row that fits |

`look` writes this same format, so a plot read with `look` can be edited and
placed again. What `look` adds to an entry that has `nbt` is for reading and is
ignored on the way back in:

| In a palette entry | Holds |
|---|---|
| `nbt` | The block entity's data as text. The one `schem place` reads |
| `tag` | The same data as an object: `entry["tag"]["Command"]`, not a search through text |
| `lootTable` | The loot table by name, when the data has one. A container has data with or without a table, so "carries data" proves nothing; this does |

## Looking

`at <plot> lcdev look [name] [cut=<n>] [scale=<n>]`, or
`cmd lcdev look <x1> <y1> <z1> <x2> <y2> <z2> [name] [cut=<n>] [scale=<n>]` for
any box.
Files go in `config/lostcitiesdevtool/views/<name>/`, and their paths are in
`data.images`, `data.plans` and `data.text`.

| File | Shows |
|---|---|
| `blocks.json` | The box as a text building, with any `notes` left on it |
| `north.png`, `east.png`, `south.png`, `west.png` | Each side as seen from outside, standing back from it |
| `top.png` | From above, north at the top |
| `sheet.png` | All five on one image, lettered N E S W T. Read this one for the outside |
| `plan-0.png`, `plan-1.png`, ... | One level each, from above, with everything over it taken away |
| `plans.png` | Every plan on one image, numbered from the lowest level. Read this one for the inside |

### Inside a building

The five views show walls and a roof. A plan looks down into one level of six
layers from its top layer, so it shows the floor, what stands on it and what
hangs under the ceiling, the way a floor plan is drawn. Level 0 is the lowest
six layers of the box.

| In `data.plans` | Holds |
|---|---|
| `level` | Counted from the bottom of the box |
| `fromY`, `toY` | The layers it shows, `toY` being the one looked down from |
| `blocks` | How many blocks stand in them. A level with none has no `image` |
| `image` | The picture |

Without `cut=`, each level is looked at from under its ceiling: from the top
layer down, a layer that covers more than half of what stands open in the layer
under it is taken for a lid and left out. So a level whose ceiling is the next
level's floor is shown whole, and one with its ceiling in its own top layer is
shown from the layer under it. `toY` says which layer that was. `cut=<n>` looks
down from layer `n` of every level, 0 to 5, whatever is there.

### Scale and colours

| Word or file | Does |
|---|---|
| `scale=<n>` | Pixels to a block, 1 to 64, for every picture. A picture is held to 4,096 pixels a side, so a large box is drawn smaller than asked. Without it a picture is fitted: 12 pixels a block for one chunk |
| `config/lostcitiesdevtool/colours.json` | A block id to `"#RRGGBB"`, as in `{"mymod:grey_paving": "#8A8A8A"}`. Read on every `look`. A block in it is drawn in that colour and not its map colour |

A map colour is what a paper map draws a block in. For a mod's blocks it is
often nothing like the texture, and a block with no map colour at all is the
same pale blue as glass, so furniture reads only by its outline. A table of
measured colours makes a plan readable. `data.colours` says how many blocks the
table gave a colour and which of its ids are not blocks.

For a box that is not cut in levels of six, a ship's decks say, look at each
deck as a box of its own, from its floor to under its ceiling: `top.png` of that
box is its plan.

A square is a block in its map colour, cut to the block's own outline: a slab is
half a square, a stair is a square with a corner out of it, a pane seen edge on
is a line. A surface set back inside its block is drawn darker, which is how a
stair seen from the front shows its step. Glass, and any block a map has no
colour for, is pale blue. A line down a picture is a chunk edge and a line across
it is every sixth layer, where one level ends.

`data.counts` is the number of each block in the box. Compare the counts of the
plot with the counts of the generated sample: that is the quickest way to see what
generation changed.

A plot's picture is as tall as its levels, so a building 21 high is drawn 24 high
with three empty layers above it.

`data.commandBlocks` is how many command blocks stand in the box, and
`data.commandBlocksRun` how many of them have fired at least once. A building
that finishes itself with command blocks holds them until its chunk has ticked:
`commandBlocks` above `commandBlocksRun` is a copy read before it was done.
The two equal and above 0 is a copy whose commands ran and left the block
standing, or could not do what they say.

## What a person changed

A person looks at a build, changes a few cells and hands it back. `diff` names
those cells and no others. It reads the world, so it does not depend on a
clipboard somebody copied before their last change.

| Command | Compares |
|---|---|
| `at <plot> lcdev diff` | The plot with how it stood when `import` or `schem place` last filled it |
| `at <plot> lcdev diff <file> [corner] [y=<n>] [name=<folder>]` | The plot with a file, set down where `schem place` with the same words would set it |
| `cmd execute in <dimension> run lcdev diff <file> <x> <y> <z> [name=<folder>]` | Any box with a file whose lowest north west corner is at that block, which is where `/place template` puts one |

**It reads from the file, or from the plot as it was, to the world as it
stands.** `was` is the first and `now` the second, and the reply says which is
which. So `added` is a block the world has and the file does not. Run before
placing a new file over an older build, `added` is what only the old build has.

| In `data` | Holds |
|---|---|
| `was`, `now` | What was compared with what, in words |
| `baseline` | With no file: `filled`, `filledBy` and `filledFrom`, when the plot was filled, by `import` or `schem place`, and from which asset or file |
| `changed` | How many cells differ |
| `byKind` | How many of each kind |
| `byLevel` | How many on each level of six, counted from the bottom. One level changed is a touch-up of a storey; every level is a rebuild |
| `sideEffects` | How many look like use and not building |
| `cells` | The first 200. `listed` is how many that is |
| `file` | `diff.json`, which holds every cell. In `views/<plot>/`, or `views/<the file's name>/` for a box, or `views/<folder>/` with `name=`. Three boxes compared with one file need three names |
| `notes` | The notes left in the box |

| In a cell | Holds |
|---|---|
| `x`, `y`, `z` | From the box's corner: east, up, south. On a plot these are the `~x ~y ~z` of `at` |
| `kind` | `added`, `removed`, `block` (another block), `state` (the same block turned or reshaped), `tag` (the same state, other data) |
| `was`, `now` | The block with every property of its state, as a command takes it and as an export's palette writes it |
| `properties` | When the block is the same and its state is not: each property that differs, as `{"shape": ["straight", "outer_left"]}` |
| `wasTag`, `nowTag` | The block entity's data, when it differs |
| `wasLootTable`, `nowLootTable` | The loot table on each side, when there is one |
| `sideEffect` | `opened`: a container that had a loot table and has none now, so somebody looked in it and it holds what it rolled. `toggled`: only `open`, `powered`, `lit` or `triggered` differs, as on a door left open. Absent on a change somebody built |

**Against a file, the world is held to what the file asks for and no more.**
With no file, two readings of the world are compared whole.

| In the file | Matches when |
|---|---|
| A state in a text building, as `oak_leaves[persistent=true]` | The block is the same and the properties the text names are. A leaf's `distance` and a pane's joins are the game's, and a generated copy has them set. Measured: with the leaf's distance changed 0 cells, with `persistent` changed 1 |
| A state in a `.schem` or a `.nbt` | The whole state is the same. Those files write every property |
| A block entity's data | Every key the file gives is there with that value. The game adds keys of its own |
| A number | Its value is the same, whatever width it was written in: `powered:0` matches the game's `0b` |
| `auto` | Always. A command block arrives in the workshop with `auto` off |

One thing a number written with no width can still do: the game itself reads
some keys only in the type it writes them in. A command block given
`TrackOutput:0` ignores it and keeps `1b`, and `diff` reports the cell, rightly.
Write those as `0b`.

Measured: a door, a chest with a loot table and a command block set to run,
pasted and untouched, differ from their file in 0 cells.

A door cannot be opened by one `setblock`: each half takes `open` from the other
as it is set, so the command is refused as changing nothing. Take the upper half
away, set the lower one open, then the upper one.

`diff` with no file needs the plot to have been filled by build dev3 or later.
A plot filled before that answers `ok: false`; import or paste it again, or
compare it with a file.

### `changes.json`, beside every export

`export` writes the same list as `changes.json` in the export's folder, next to
`pack.mcmeta`, with its path in `data.changes`. So an export a person sends
already says which sixteen cells of 7,200 are theirs.

| In the file | Holds |
|---|---|
| `plots` | One entry for each exported plot that was filled by an `import` or a `schem place` |
| In an entry | `plot`, `name`, then `filled`, `filledBy`, `filledFrom`: when it was filled, by which command, from which asset or file. The export may reach its reader days after the design moved on, and this says which version it started from |
| | `changed`, `byKind`, `byLevel`, `sideEffects`, `cells` (up to 5,000) and `notes`, as `diff` gives them |
| `noBaseline` | The exported plots that were filled before this was kept, or built by hand. They are not compared at all, so nothing is said about them |
| `changed` | The cells over all plots |

Everything is compared: the block, every property of its state, and all of a
block entity's data. A container somebody filled, emptied or opened is a cell
of kind `tag`. `was` is the block as the game held it after the import, which
can differ from the asset: a stair at a corner reads `shape=outer_left` there
where the part says straight, and that is what the person saw.

The file is written when at least one exported plot has something to compare
with. It is beside the pack and not of it: the game ignores it, and `install`
copies only `data` and `pack.mcmeta`.

### Handing over a touch-up that is not on a plot

A person who changed a generated building, or anything else in a world, runs
one command in their game and sends the folder it names:

```
/lcdev look <x1> <y1> <z1> <x2> <y2> <z2> touchup
```

That writes the box from the world, states and block entity data included, to
`config/lostcitiesdevtool/views/touchup/blocks.json`. Put the file among the
schematics of a server that holds the build as it was, and
`lcdev diff <that file> <x> <y> <z>` there names the cells they changed.

### Notes

`/lcdev note <words>` leaves words on the block a player is looking at, within
32 blocks. From a program it goes on the block the command stands on:
`cmd execute in <dimension> positioned <x> <y> <z> run lcdev note <words>`.

| Command | Does |
|---|---|
| `lcdev note <words>` | Leaves a note. One a block: a second replaces the first |
| `lcdev note list` | Every note in the dimension, with its place |
| `lcdev note clear` | Takes away the one looked at, or stood on |
| `lcdev note clear all` | Takes away every note in the dimension |

A note is `{x, y, z, text, block}`, placed from the corner of whatever box it
is read in. `look` gives them in `data.notes` and in `blocks.json`, `diff` in
`data.notes`, and an export in `changes.json`. A note is on a place and stays
when the block there changes.

## Settings an export needs

| On | Command | Why |
|---|---|---|
| `core` | `lcdev plot set namespace <ns>` | The pack's namespace. Buildings are `<ns>:<name>` |
| `core` | `lcdev plot set worldStyle main` | The world style the pack writes |
| `core` | `lcdev plot set packName <words>` | The pack's title |
| The plot | `lcdev plot set name <name>` | The building's name |
| The plot | `lcdev plot set citystyles <style>` | The city style that uses it. A building no city style names is exported and never built: `export` warns and `verify` lists it in `neverChosen` |
| The plot | `lcdev plot set factor 1.0` | Its weight against the other buildings |

Each goes through `at`, as in `at core lcdev plot set namespace town`.
`at <plot> lcdev plot keys` lists every setting that plot takes.

### A test city worth looking at

A default city is ruined, exploded and crossed by highways, which hides whether a
building generated as built. These eight profile keys give a flat, whole city:

```
cmd lcdev profile set cityChance 1.0
cmd lcdev profile set buildingChance 1.0
cmd lcdev profile set highwayDistanceMask 0
cmd lcdev profile set railwaysEnabled false
cmd lcdev profile set ruinChance 0.0
cmd lcdev profile set explosionChance 0.0
cmd lcdev profile set miniExplosionChance 0.0
cmd lcdev profile set generateLoot false
```

A key Lost Cities does not have is refused, and so is a value of the wrong type.
Measured with these keys at radius 8: 259 of 289 chunks were city and 216 held a
building.

## Verify

`verify` and `survey` look at a square of chunks, 17 by 17 at the default radius
of 8. The radius is 32 at most. The square's middle is where the command runs,
which from the driver is the world's spawn, unless a word moves it.

| Word after the radius | Does |
|---|---|
| `centre=<x>,<z>` | Puts the middle of the square on that chunk. A pack laid out in regions has buildings no square round the spawn reaches |
| A namespace, as in `town` | Lists that namespace's buildings no chunk chose. `verify` gives the pack's own without being asked |
| A building, as in `town:townhouse` | Generates that one before the others |
| `samples=<n>` | Up to `n` samples of each building, 1 to 8. Three without it |

A run generates the first chunk of each building it found, 64 chunks at most.
The buildings named come first, then those of the namespaces given, then the
rest, so in a pack larger than that the ones asked about are the ones generated.

| In `data` | Holds |
|---|---|
| `centreChunkX`, `centreChunkZ`, `radius`, `chunks` | The square that was looked at |
| `cityChunks`, `buildingChunks` | How much of the square is city, and how much of that is built on |
| `buildings` | `{id, chunks, variants, floors, samples}` for each building chosen, the pack's and Lost Cities' own. `floors` is every height it was met at, and `variants` how many different lists of parts its copies were built from |
| `multibuildings` | The same for each multibuilding placed whole, with `chunksX` and `chunksZ` |
| `neverChosenCount`, `neverChosen` | How many buildings of the namespaces no chunk chose, and the first hundred of them |
| `namedNotChosen` | The buildings asked for by name that no chunk in the square chose |
| `faults`, `planFaults` | `{chunkX, chunkZ, fault}` for each chunk that failed. Any makes `ok` false |

A sample is one place a building was chosen for, up to three a building. They
are chosen to differ: a copy of a height not sampled yet, or built from a list
of parts not sampled yet, takes the place of a sample that repeats another. So
a building that comes in three heights has one sample of each, and when
`floors` lists more heights than there are samples, `samples=<n>` covers them.

| In a sample | Holds |
|---|---|
| `chunkX`, `chunkZ`, `groundY` | Where it stands |
| `floors`, `cellars` | What Lost Cities gave it. `floors` is the levels less one |
| `parts` | The part drawn on each level, bottom first |
| `look` | The `lcdev look` command for its box. Run it under `execute in <dimension> run`. On every sample: looking at a box is what generates it, so it works on one this run did not reach |
| `generated` | Whether this run generated it. The two below are there only when it did |
| `blocks` | How many blocks generated |
| `commandBlocks` | How many of them are command blocks. Above 0, the copy was read before its command blocks ran |
| `counts` | The twelve commonest of them. `look` gives every one |

Only the first chunk of each building is generated, 64 chunks at most, so
`verify` is quick: measured on chunks that did not exist yet, the command took 5
seconds at radius 8 and 8 seconds at radius 32. The restart round it is the slow
part.

The city mixes the pack's buildings with Lost Cities' own. Measured: one townhouse
at factor 1.0 was chosen for 61 of 216 built chunks.

A pack that fails when generated still loads. Measured: one character no palette
defines, in one part, gave 11 faults at radius 6, each
`Could not find entry 'Ω' in the palette for part 'agentns:tower_f0'!`, and
`verify` exited 1.

## What Lost Cities does to a building

Measured by building, generating and counting. Expect all of it.

| What | Measured |
|---|---|
| A doorway is cut in the middle of an outer wall | Columns 7 and 8 of the wall are emptied on the second and third layers of a level, and the layer above them is filled with the wall's own block. The townhouse got three, one on each storey and each on a different side: 12 of its 144 glass panes went, and its 696 bricks were moved and not lost. A gold tower lost 28 of 720 wall blocks |
| Doors are put in | A hall two chunks wide gained 8 `spruce_door` and lost 8 of 1,104 wall blocks |
| Panes change state | Panes on an outer wall came back joined on their outer side as well (`west=true` on the west wall), on the storeys the west wall's were and on every storey of the north wall. Same block, different state, which is what a pane does when a block is put against it |
| The neighbours show in the box | 18 vines, all hanging from a taller building to the west |
| Everything else stays | Planks, stone bricks, roof slab and lanterns generated in the numbers built: 576, 404, 256, 12 |
| Levels that are the same become one part | Three identical storeys and a roof exported as 2 part files, the storey part used on three levels |

Keep columns 7 and 8 of every outer wall clear of anything that matters, on the
second to fourth layers of each level. Measured on a one chunk building only.

## The whole thing once

A townhouse 16 by 16 and 21 high, written as `townhouse.json` in the schematics
folder. Replies are cut down to the fields read.

```
start                                          {"ok": true, "started": true, "seconds": 20}
cmd lcdev workshop build
cmd lcdev schem info townhouse.json            size [16,21,16], levels 4, row building/1x1
at building/1x1/0 lcdev schem place townhouse.json
                                               placed 2088, settings {"cellars": 0, "floors": 3}
at building/1x1/0 lcdev look                   counts: bricks 696, glass_pane 144, smooth_stone 256
cmd lcdev profile set cityChance 1.0           and the seven other keys above
at core lcdev plot set namespace town
at core lcdev plot set worldStyle main
at core lcdev plot set packName Town test
at building/1x1/0 lcdev plot set name townhouse
at building/1x1/0 lcdev plot set citystyles towncity
at building/1x1/0 lcdev plot set factor 1.0
cmd lcdev export townpack -f                   ok, buildings 1, parts 2, no warnings
verify townpack 8                              ok, faults 0, town:townhouse chosen for 61 chunks
cmd execute in lostcities:lostcity run lcdev look -112 83 -64 -97 119 -49 townhouse
                                               counts: bricks 696, glass_pane 132, smooth_stone 256
uninstall                                      after a stop, when done
```

## When something is refused

| Reply | Cause | Do |
|---|---|---|
| `port 25565, this server's game port, is held by another program` | Another server is running on this machine | Stop it, or give this one `--port` |
| `the server stopped while starting ... it could not open port 25565` | Another program took the port between the look at it and the server opening it | Start again, or give this one `--port` |
| `port 25575, this server's RCON port, was taken ... has been ended` | The same, for RCON. The server came up with no way to reach it, so the driver ended the process it had started | Start again, or give this one `--rcon-port` |
| `a server holds this world and does not answer RCON` | It is still starting or stopping | Wait and try again |
| `a server answers RCON on port 25575 and does not hold the world` | Another server has the same RCON port and password. Nothing was sent to it | Give this server its own `rcon.port` |
| `the server did not answer in JSON` | The command threw inside the server, and the text after the colon says what. Or the DevTool on the server is missing or too old | Read the text. Install the DevTool this file came with |
| `a command over RCON is at most 1400 bytes` | The command is too long | Use a script or a text building |
| `the server is running. Stop it first` | `install` or `uninstall` with the server up | `stop`, or use `verify`, which stops it itself |
| `the pack has no profile` | The pack was exported with `plot`, which writes one building alone | Export the whole workshop: `lcdev export <pack> -f` |

## What changed, build by build

A dev build is the number after `dev` in the jar's name. The release is
`3.5.0-7.5`.

| Build | Changed for a caller |
|---|---|
| 3.5.0-7.5 | `rotations`, `skins` and `connections` apply where a scattered file places a building or multibuilding, and a scattered file can set the same three itself. `[0]` and `[]` switch the building's off. Three new findings: a key nothing reads on a scattered file, `rotations` on one that only ever stands beside a highway, and a skin's `palette` no pack has. In a pack read through KubeJS, good files are no longer named as unreadable |
| | `look` names scattered units in `chunkPlans`: `scattered` is `true`, `id` is the scattered file, `building` and `multibuilding` what it places, `nearhighway` whether it stands by a road, with `rotation` and `skin` as for a city building |
| 3.4.0-7.5 | A turned multibuilding keeps its turn and skin in chunks planned while the server started, and `census` names it by its own id. A block whose own `rotate()` does nothing is turned by its `facing`, `axis`, `rotation` and side names, and the load no longer warns about it |
| | `census [radius] [centre=x,z] [cells]`: each group's chunks, instances, share, turns and skins, and how often side-by-side chunks hold the same group. `cells` lists every chunk's building, turn and skin |
| | `verify` samples carry `rotation` and `skin`; a turned multibuilding is listed under the one it was turned from. `look` over a generated city gives `chunkPlans` |
| | New asset keys read at load: `rotations`, `skins`, `skinmode`, `connections`, `group`, city style `selection`, `multiselection`, `skinrules`. A bad value is a finding, and the asset generates as Lost Cities has it |
| 3.3.0-7.5 | Against a file, `diff` holds the world to what the file asks for: the properties a text building names, and a number by its value. A leaf's `distance` and a pane's joins in a generated copy are no longer changes |
| | `diff` answers with `was` and `now`, `byLevel`, and `properties` in a cell. With no file it gives `baseline`: when, how and from what the plot was filled |
| | `diff ... name=<folder>` says where `diff.json` goes |
| | `changes.json` carries `filled`, `filledBy`, `filledFrom` and `byLevel` for each plot, and says what is compared |
| | A plan is taken from under a level's ceiling without `cut=` |
| | `look ... scale=<n>`, and `colours.json` for a caller's own colours |
| | `commandBlocksRun` beside `commandBlocks`, in `look` and in a sample |
| dev3 | `lcdev diff`: the cells a person changed, against a file or against how the plot was last imported or pasted |
| | `export` writes `changes.json` beside the pack: what changed on each plot since it was filled |
| | `look` writes a plan of every level, `plan-<n>.png` and `plans.png`, and takes `cut=<n>` |
| | `look` on a plot takes a name for its folder |
| | A palette entry in `blocks.json` has `tag`, the data as an object, and `lootTable` |
| | `lcdev note`: words left on a block, handed on by `look`, `diff` and `export` |
| | Samples of a building cover its heights and its lists of parts. `samples=<n>`, `variants`, `floors` |
| | `commandBlocks` in `look` and in a generated sample |
| | `--port` and `--rcon-port`. `start` answers with `port` and `rconPort` |
| | A port taken after `start` looked is named in the refusal, from the server's own output |
| | `start` waits for the server's own word that RCON is open, so another server answering on that port while this one loads is not taken for it |
| dev2 | `survey`, for a pack this did not install, in any dimension |
| | `verify` and `survey` take `centre=<x>,<z>` and building names after the radius; named buildings are generated first |
| | Every sample has `look`, generated or not. `generated` says which |
| | `neverChosenCount`; `neverChosen` stops at a hundred; `namedNotChosen` |
| | A refusal by the game itself is in `failures`, not only in `text` |
| | A finding has `namespace`, and `lcdev findings <namespace>` keeps one pack's |
| | Pictures draw a block by its outline, and a surface set back in its block darker |
| dev1 | The first build handed out. Its jar is named `3.1.2-7.5-dev` |

## Not measured

- Nothing here was run by a player in the game. Every step went through RCON.
- The driver ran on Windows only.
- Roads, bridges, parks and the other rows were not built end to end. Buildings,
  one multibuilding and one street part were.
- `diff` was measured here on a plot and on a box in the workshop. Against a
  generated copy it was run by its first users and not here, and with a file
  saved by another tool it was not run.
- A note left by a player looking at a block. Every note here was left by
  position.
- Which layer a plan is taken from was measured on two rooms built for the
  check, one with a ceiling in its own level and one without. Reported from a
  furnished bungalow: under the ceiling reads, and from the ceiling shows a
  white square.
- `colours.json` was measured on one block. A table of thousands was not timed.
