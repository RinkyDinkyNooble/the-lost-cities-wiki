# Building for Lost Cities from a program

For an AI or a script that has a shell and no game window. `lcdev.py` drives a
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
placed again.

## Looking

`at <plot> lcdev look`, or `cmd lcdev look <x1> <y1> <z1> <x2> <y2> <z2> [name]`
for any box. Files go in `config/lostcitiesdevtool/views/<name>/`, and their
paths are in `data.images` and `data.text`.

| File | Shows |
|---|---|
| `blocks.json` | The box as a text building |
| `north.png`, `east.png`, `south.png`, `west.png` | Each side as seen from outside, standing back from it |
| `top.png` | From above, north at the top |
| `sheet.png` | All five on one image, lettered N E S W T. Read this one |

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

A run generates the first chunk of each building it found, 64 chunks at most.
The buildings named come first, then those of the namespaces given, then the
rest, so in a pack larger than that the ones asked about are the ones generated.

| In `data` | Holds |
|---|---|
| `centreChunkX`, `centreChunkZ`, `radius`, `chunks` | The square that was looked at |
| `cityChunks`, `buildingChunks` | How much of the square is city, and how much of that is built on |
| `buildings` | `{id, chunks, samples}` for each building chosen, the pack's and Lost Cities' own |
| `multibuildings` | The same for each multibuilding placed whole, with `chunksX` and `chunksZ` |
| `neverChosenCount`, `neverChosen` | How many buildings of the namespaces no chunk chose, and the first hundred of them |
| `namedNotChosen` | The buildings asked for by name that no chunk in the square chose |
| `faults`, `planFaults` | `{chunkX, chunkZ, fault}` for each chunk that failed. Any makes `ok` false |

A sample is one place a building was chosen for, up to three a building:

| In a sample | Holds |
|---|---|
| `chunkX`, `chunkZ`, `groundY` | Where it stands |
| `floors`, `cellars` | What Lost Cities gave it. `floors` is the levels less one |
| `parts` | The part drawn on each level, bottom first |
| `look` | The `lcdev look` command for its box. Run it under `execute in <dimension> run`. On every sample: looking at a box is what generates it, so it works on one this run did not reach |
| `generated` | Whether this run generated it. The two below are there only when it did |
| `blocks` | How many blocks generated |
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
| `port 25565, this server's game port, is held by another program` | Another server is running on this machine | Stop it, or change `server-port` |
| `a server holds this world and does not answer RCON` | It is still starting or stopping | Wait and try again |
| `a server answers RCON on port 25575 and does not hold the world` | Another server has the same RCON port and password. Nothing was sent to it | Give this server its own `rcon.port` |
| `the server did not answer in JSON` | The command threw inside the server, and the text after the colon says what. Or the DevTool on the server is missing or too old | Read the text. Install the DevTool this file came with |
| `a command over RCON is at most 1400 bytes` | The command is too long | Use a script or a text building |
| `the server is running. Stop it first` | `install` or `uninstall` with the server up | `stop`, or use `verify`, which stops it itself |
| `the pack has no profile` | The pack was exported with `plot`, which writes one building alone | Export the whole workshop: `lcdev export <pack> -f` |

## What changed, build by build

The build is the number after `dev` in the jar's name.

| Build | Changed for a caller |
|---|---|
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
