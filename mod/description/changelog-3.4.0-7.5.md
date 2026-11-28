# 3.4.0-7.5

For The Lost Cities 7.5.1 to 7.5.6, on Minecraft 1.20.1 and Forge 47+.

A building can now be turned, reskinned and kept from repeating, from keys in its own
files. One building file covers all four turns and every colourway, so a city style's
list stays short and a city stops looking like one building stamped out.

| Your game | Your Lost Cities | Download |
|---|---|---|
| 1.21.11, NeoForge | 9.4.0 to 9.5.6 | `3.2.0-9.x` |
| 1.21 or 1.21.1, NeoForge | 8.0.0 to 8.4.6 | `3.2.0-8.x` |
| 1.20.1, Forge | 7.5.1 to 7.5.6 | `3.4.0-7.5` |
| 1.20.1, Forge | 7.4.12 | `3.0.0` |

Every key below is read by the DevTool only. Lost Cities skips keys it does not know,
so a pack that uses them still loads and generates without the DevTool, as plain Lost
Cities buildings. `variants = false` in `lostcities_devtool-common.toml` does the same
with the DevTool installed.

## Turn a building

```json
"rotations": [0, 90, 180, 270]
```

On a building or a multibuilding. Each placed copy rolls one of the listed turns from
the world seed and where it stands, so a chunk generates the same however often it is
asked. `{"0": 2, "90": 1}` weights them.

| What | How it turns |
|---|---|
| Every block | By the game's own turning, not only the stairs and doors Lost Cities turns |
| A modded block that cannot turn itself | By its `facing`, `axis`, `rotation` and side values. FastPaintings' paintings are one |
| A block tagged `lostcities_devtool:keep_facing` | Not at all |
| A command block | Its `~ ~ ~` offsets, the block states it names, `Rotation` and `yaw` |
| A multibuilding | Its whole grid, placed against its turned size, its floors and palette from the building at its written (0, 0) |
| Streets, fronts, stairs, bridges, scattered units | As Lost Cities has them, so a front still faces the street |

## Reskin a building

```json
"skins": [
  {"name": "base", "factor": 2},
  {"name": "dark", "factor": 1, "palette": "mypack:dark", "map": {"minecraft:white_concrete": "minecraft:gray_concrete"}}
]
```

On a multibuilding, a building or a part. One skin per placed copy: every chunk of a
multibuilding and every part in it wears the same one. A part's entry of that name is
laid with it; a part with no entry of that name keeps its own look. `keep` names
characters a map leaves alone, `commands: true` applies the map inside command blocks,
and `final: true` stops city rules applying on top. `"skinmode": "own"` on a part rolls
its own list whatever its building wears.

City styles take `skinrules`: swap blocks, block states, tags or palette characters,
for chosen buildings, floors or biomes. `"skinrules": false` on a building opts it out.

## Stop a city repeating itself

| Key | On | Does |
|---|---|---|
| `"selection": "norepeat"` | city style | No two side-by-side one-chunk buildings of one group. Measured: 0 pairs of 83, against 14 of 95 without it |
| `"multiselection": "deck"` | city style | No area draws one multibuilding twice while the list has others. Measured: 0 areas of 9, against 4 of 9 |
| `"group": "<name>"` | building, multibuilding | Several files that count as one for both |

## Panes, fences and walls

`"connections"` on a building or a part. `"keep"` places each block's state as the
palette wrote it. `"settle"` works panes, bars, fences, walls and stairs out again once
the chunks beside them exist, so a pane at a chunk's edge joins the building next door.
Measured: every east-edge pane right, against about half without it.

## Ask what a city holds

`/lcdev census [radius] [centre=x,z] [cells]`: each building group's chunks, copies,
share, turns and skins, and how often side-by-side chunks hold the same group. `cells`
lists every chunk. `verify` and `look` now name each chunk's turn and skin.

## Also

- `fixNeighbourLeak` in the config, off by default: Lost Cities keeps every chunk's
  plan alive through its neighbours. Measured over 576 chunks: 117,024 plans alive
  without it, 1,037 with it, the city the same.
- New load checks: a multibuilding wider than the world style's `areasize` (turned
  too), a multibuilding chunk with no part for its floor count, a building palette
  redefining a style character, a turned part smaller than a chunk.
- The import now finds the units a world style's `scattered` list names.

## Supported range

Unchanged: 7.5.1 through 7.5.6. Built and checked against 7.5.6.

## Not checked

- The wiki pages for these keys are still to come; this changelog is their reference
  for now.
- A world generated with `settle` and stopped before the chunks beside a building were
  ever saved loses that building's settling.
