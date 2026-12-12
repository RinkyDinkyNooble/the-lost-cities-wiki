"""Rotations, skins and connections on scattered units, generated and read back.

    python mod/tools/check-scattered-variants.py          both boots
    python mod/tools/check-scattered-variants.py quick    `variants` on only
    python mod/tools/check-scattered-variants.py twice    off, then off again: what two boots of
                                                          one seed differ in by themselves

Boots the rig over one fixture and one seed with the DevTool's `variants` switch on,
then with it off. `look` names each unit, its turn and its skin from Lost Cities' plan;
every claim is then a block that only the fixture places, counted where the claim says
it must stand. With the switch off, every unit must stand as Lost Cities has it.

The Lost City dimension has no city and no highway, and one unit in every 3 by 3 area:

  1. A building's `rotations` turns it where it is scattered: both floors, `parts2`, a
     stair, a block outside Lost Cities' rotatable tag, a command block's command, and the
     columns under it. A block tagged `lostcities_devtool:keep_facing` keeps its facing.
  2. The scattered file's `rotations: [0]` switches that off.
  3. The scattered file's own `rotations` and `skins`, over a building with neither.
  4. A 2 by 1 multibuilding turned a quarter: grid, footprint and parts agree. With
     `connections: settle`, a pane at the edge of one half always joins the other half.
  5. A building's skin, its part's entry of the same name, and the columns under it.
  6. The scattered file's `skins: []` switches all of that off.
  7. `rotatable: true` alone, away from a highway, turns nothing.
  8. Four weighted turns land on more than one.
     A scattered file's `rotations` and `skins` over a multibuilding: one roll for every chunk.
  9. `connections: keep` on the scattered file places a pane as written, and turned, in
     the part and in the columns under it. A tree that grows against a column afterwards
     still reshapes the panes its leaves touch, which is the game's own.
 10. A part 10 blocks wide turns about the chunk's middle.
 11. A unit with none of the keys stands on the same spot with the same blocks whether
     `variants` is on or off, and so does every unit that no turn gives another footprint.
 15. A skin naming a palette no pack has is laid without it, and the chunk still stands.
 16. A multibuilding asked for as `<id>.r270` stands turned 270, its parts with it. One
     whose own file is called `x.r90` stands as written.
 17. A multibuilding beside a highway takes no turn from `rotations`, and where Lost Cities
     turned it every block of every chunk turns, h_half's too, where only one of its two
     buildings has a key.

The overworld has small cities and highways:

 12. A unit beside a highway takes no turn from `rotations`; the same file listed a
     second time without `nearhighway` does.
 13. A unit Lost Cities turned to face its road, with skins, has every block turned with it.
 14. One with no key is as Lost Cities has it: its stair turned, its terracotta not.
"""
import io
import json
import os
import re
import shutil
import sys
import time

sys.path.insert(0, "testrig")
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
import rig  # noqa: E402
from rig import fail, failures  # noqa: E402

SERVER = rig.SERVER
JAR = rig.jar()
CITY = "lostcities:lostcity"
OVERWORLD = "minecraft:overworld"
WORLD = os.path.join(SERVER, "world")
LC_CONFIG = os.path.join(SERVER, "config", "lostcities")
MOD_CONFIG = os.path.join(SERVER, "config", "lostcities_devtool-common.toml")
NS = "spack"
QUICK = "quick" in sys.argv[1:]
TWICE = "twice" in sys.argv[1:]

LOW, HIGH = 40, 250    # the Lost City dimension ends at 255, and a unit may stand on a mountain
DEST = 4000           # where a count copies to, kept loaded
BOX = 8               # chunks a side of one look
FIELD = 4             # looks a side over the dimension with no highways
ROADS = 48            # looks for units beside a highway

GLAZED = "minecraft:%s_glazed_terracotta"
CORNER = GLAZED % "green"      # (0, 0) of a part, facing north as written
SECOND = GLAZED % "red"        # (0, 15) of a `parts2` part
UNDER = GLAZED % "black"       # (0, 0) of the support part, facing north as written
UNDER_RED = GLAZED % "white"   # what the red skin makes of it
KEPT_FACING = GLAZED % "yellow"  # (5, 0), facing north as written, tagged to stay so
COMMAND = "setblock ~1 ~ ~ minecraft:birch_stairs[facing=north,half=bottom]"   # at (2, 2)
TURNED_COMMAND = "setblock ~ ~ ~1 minecraft:birch_stairs[facing=east,half=bottom]"
STAIR = "minecraft:oak_stairs"  # (3, 0), facing north as written
PANE = "minecraft:glass_pane"
SIDES = ("north", "east", "south", "west")
STEP = {"north": (0, -1), "east": (1, 0), "south": (0, 1), "west": (-1, 0)}


def at(q, x, z):
    """Where a cell of a 16 by 16 part stands after q quarter turns."""
    for _ in range(q):
        x, z = 15 - z, x
    return x, z


# ------------------------------------------------------------------ the fixture

def part(marks, palette, wide=16, **extra):
    rows = [["F" * wide for _ in range(16)], [[" "] * wide for _ in range(16)]]
    for (x, z), ch in marks.items():
        rows[1][z][x] = ch
    doc = {"xsize": wide, "zsize": 16,
           "palette": {"palette": [{"char": "F", "block": "minecraft:white_concrete"},
                                   {"char": " ", "block": "minecraft:air"}]
                       + [dict({"char": c}, **(b if isinstance(b, dict) else {"block": b}))
                          for c, b in palette.items()]},
           "slices": [["".join(r) for r in layer] for layer in rows]}
    doc.update(extra)
    return doc


def building(name, floors=1, **extra):
    doc = {"filler": "F", "minfloors": floors, "maxfloors": floors, "mincellars": 0, "maxcellars": 0,
           "parts": [{"part": NS + ":" + name}]}
    doc.update(extra)
    return doc


FACED = {"Q": CORNER + "[facing=north]", "T": STAIR + "[facing=north,half=bottom]"}
MARKS = {(0, 0): "Q", (3, 0): "T"}
RED = {"name": "red", "map": {"minecraft:lime_wool": "minecraft:red_wool", UNDER: UNDER_RED}}


def write_pack(root):
    base = os.path.join(root, "data", NS, "lostcities")

    def put(folder, name, doc):
        os.makedirs(os.path.join(base, folder), exist_ok=True)
        io.open(os.path.join(base, folder, name + ".json"), "w", encoding="utf-8",
                newline="\n").write(json.dumps(doc, indent=2))

    def unit(name, placed, **extra):
        doc = {"terrainheight": "highest", "terrainfix": "repeatslice", "heightoffset": 12,
               "supportpart": NS + ":p_under"}
        doc.update({"multibuilding": NS + ":" + placed} if placed.startswith("m_")
                   else {"buildings": [NS + ":" + placed]})
        doc.update(extra)
        put("scattered", name, doc)

    def world(name, areasize, entries):
        put("worldstyles", name, {
            "outsidestyle": "outside",
            "citystyles": [{"factor": 1.0, "citystyle": "citystyle_standard"}],
            "scattered": {"areasize": areasize, "chance": 1.0, "weightnone": 0,
                          "list": [dict({"name": NS + ":" + n, "weight": 10}, **more) for n, more in entries]}})

    put("parts", "p_under", {"xsize": 16, "zsize": 16,
                             "palette": {"palette": [{"char": "U", "block": UNDER + "[facing=north]"}]},
                             "slices": [["U" + " " * 15] + [" " * 16] * 15]})
    put("parts", "p_second", {"xsize": 16, "zsize": 16,
                              "palette": {"palette": [{"char": "2", "block": SECOND}]},
                              "slices": [[" " * 16] * 16, [" " * 16] * 15 + ["2" + " " * 15]]})
    put("parts", "p_panes", {"xsize": 16, "zsize": 16,
                             "palette": {"palette": [{"char": "P", "block": PANE + "[east=true,west=true]"}]},
                             "slices": [[" " * 6 + "P" + " " * 9] + [" " * 16] * 15]})
    put("parts", "p_faced", part({**MARKS, (5, 0): "H", (2, 2): "C"},
                                 {**FACED, "H": KEPT_FACING + "[facing=north]",
                                  "C": {"block": "minecraft:command_block[facing=up]", "tag": {"Command": COMMAND}}}))
    put("parts", "p_small", part(MARKS, FACED, wide=10))
    put("parts", "p_wool", part({**MARKS, (4, 4): "W", (6, 4): "E"},
                                {**FACED, "W": "minecraft:lime_wool", "E": "minecraft:lime_concrete"},
                                skins=[{"name": "red", "map": {"minecraft:lime_concrete": "minecraft:red_concrete"}}]))
    # As p_wool with no keys. A part's own `skins` count as a key wherever it is laid.
    put("parts", "p_dull", part({**MARKS, (4, 4): "W", (6, 4): "E"},
                                {**FACED, "W": "minecraft:lime_wool", "E": "minecraft:lime_concrete"}))
    put("parts", "p_pane", part({**MARKS, (4, 5): "P"}, {**FACED, "P": PANE + "[east=true,west=true]"}))
    put("parts", "p_left", part({**MARKS, (8, 8): "L", (15, 5): "P"},
                                {**FACED, "L": GLAZED % "cyan", "P": PANE}))
    put("parts", "p_right", part({**MARKS, (8, 8): "R", (0, 5): "S"},
                                 {**FACED, "R": GLAZED % "purple", "S": "minecraft:white_concrete"}))

    put("buildings", "b_turn", building("p_faced", floors=2, rotations=[90],
                                        parts2=[{"part": NS + ":p_second"}]))
    put("buildings", "b_plain", building("p_wool"))
    put("buildings", "b_dull", building("p_dull"))
    put("buildings", "b_skin", building("p_wool", skins=[RED]))
    put("buildings", "b_any", building("p_faced", rotations={"0": 1, "90": 1, "180": 1, "270": 1}))
    put("buildings", "b_pane", building("p_pane"))
    both = {(8, 8): "I", **MARKS, (4, 4): "W", (6, 4): "E"}
    wool = {**FACED, "W": "minecraft:lime_wool", "E": "minecraft:lime_concrete"}
    put("parts", "p_west", part(both, {**wool, "I": GLAZED % "cyan"}))
    put("parts", "p_east", part(both, {**wool, "I": GLAZED % "purple"}))
    put("buildings", "b_west", building("p_west"))
    put("buildings", "b_east", building("p_east"))
    put("buildings", "b_west_red", building("p_west", skins=[RED]))
    grid = [[NS + ":b_west"], [NS + ":b_east"]]
    put("multibuildings", "m_plain", {"dimx": 2, "dimz": 1, "buildings": grid})
    put("multibuildings", "m_own.r90", {"dimx": 2, "dimz": 1, "buildings": grid})
    put("multibuildings", "m_road", {"dimx": 2, "dimz": 1, "rotations": [90],
                                     "buildings": [[NS + ":b_west_red"], [NS + ":b_east"]]})
    # One key in the whole unit, on one of its two buildings.
    put("multibuildings", "m_half", {"dimx": 2, "dimz": 1,
                                     "buildings": [[NS + ":b_west_red"], [NS + ":b_east"]]})
    put("buildings", "b_small", building("p_small"))
    put("buildings", "b_left", building("p_left"))
    put("buildings", "b_right", building("p_right"))
    put("multibuildings", "m_pair", {"dimx": 2, "dimz": 1, "rotations": [90], "connections": "settle",
                                     "buildings": [[NS + ":b_left"], [NS + ":b_right"]]})

    unit("s_turn", "b_turn")
    unit("s_off", "b_turn", rotations=[0])
    unit("s_own", "b_plain", rotations=[180], skins=[RED])
    unit("s_multi", "m_pair")
    unit("s_skin", "b_skin")
    unit("s_bare", "b_skin", skins=[])
    unit("s_rotatable", "b_dull", rotatable=True)
    unit("s_any", "b_any")
    unit("s_keep", "b_pane", rotations=[90], connections="keep", supportpart=NS + ":p_panes")
    unit("s_small", "b_small", rotations=[180])
    unit("s_none", "b_dull")
    unit("s_over", "m_plain", rotations=[270], skins=[RED, {"name": "base"}])
    unit("s_lost", "b_dull", skins=[dict(RED, palette=NS + ":no_such_palette")])
    unit("s_copy", "m_plain.r270")
    unit("s_named", "m_own.r90")
    world("field", 3, [(n, {}) for n in ("s_turn", "s_off", "s_own", "s_multi", "s_skin", "s_bare",
                                         "s_rotatable", "s_any", "s_keep", "s_small", "s_none", "s_over", "s_lost", "s_copy", "s_named")])
    unit("h_both", "b_turn")
    unit("h_skin", "b_plain", rotatable=True, skins=[RED])
    unit("h_plain", "b_dull", rotatable=True)
    unit("h_pair", "m_road", rotatable=True)
    unit("h_half", "m_half", rotatable=True)
    near = {"nearhighway": True}
    world("roads", 3, [("h_both", near), ("h_skin", {**near, "weight": 25}), ("h_plain", near), ("h_pair", near),
                       ("h_half", near),
                       # Found everywhere, where those above need a road.
                       ("h_both", {"weight": 3})])
    tags = os.path.join(root, "data", "lostcities_devtool", "tags", "blocks")
    os.makedirs(tags, exist_ok=True)
    io.open(os.path.join(tags, "keep_facing.json"), "w", encoding="utf-8", newline="\n").write(
        json.dumps({"values": [KEPT_FACING]}))
    io.open(os.path.join(root, "pack.mcmeta"), "w", encoding="utf-8", newline="\n").write(
        json.dumps({"pack": {"pack_format": 15, "description": "scattered variants fixture"}}, indent=2))


def profile(style, cities, lostcity):
    return {"cities": cities,
            "lostcity": dict({"railwaysEnabled": False, "ruinChance": 0.0, "generateLoot": False,
                              "worldStyle": NS + ":" + style}, **lostcity),
            "explosions": {"explosionChance": 0.0, "miniExplosionChance": 0.0}}


PROFILES = {
    "sfield": profile("field", {"cityChance": 0.0}, {"highwayDistanceMask": 0}),
    "sroads": profile("roads", {"cityChance": 0.01, "cityMinRadius": 40, "cityMaxRadius": 60},
                      {"highwayGenerationMode": "LEGACY", "highwayRequiresTwoCities": False,
                       "highwayPerlinFactor": 0.0, "highwayMainPerlinScale": 2.0, "highwaySecondaryPerlinScale": 2.0,
                       # High enough over the ground that few stretches are tunnels.
                       "highwayLevelFromCities": 4, "highwayNetworkLevel": 5}),
}


def install(variants):
    if os.path.isdir(WORLD):
        shutil.rmtree(WORLD)
    write_pack(os.path.join(WORLD, "datapacks", NS))
    folder = os.path.join(LC_CONFIG, "profiles")
    os.makedirs(folder, exist_ok=True)
    for name, doc in PROFILES.items():
        io.open(os.path.join(folder, name + ".json"), "w", encoding="utf-8",
                newline="\n").write(json.dumps(doc, indent=2))
    io.open(os.path.join(LC_CONFIG, "common.toml"), "w", encoding="utf-8", newline="\n").write(
        '[profiles]\n\tdimensionsWithProfiles = ["%s=sfield", "%s=sroads"]\n' % (CITY, OVERWORLD))
    io.open(MOD_CONFIG, "w", encoding="utf-8", newline="\n").write(
        "[variants]\n\tvariants = %s\n" % ("true" if variants else "false"))


# ------------------------------------------------------------------ reading

def look(con, dim, bx, bz):
    """The scattered units on one box of chunks, generating it: (x, z) to what `look` says."""
    x, z, n = bx * BOX * 16, bz * BOX * 16, BOX * 16 - 1
    raw = con.command("execute in %s run lcdev json lcdev look %d 200 %d %d 200 %d slook"
                      % (dim, x, z, x + n, z + n))
    try:
        plans = json.loads(raw)["data"]["chunkPlans"]
    except (ValueError, KeyError):
        raise SystemExit("look did not answer: " + raw[:400])
    con.command("execute in %s run forceload add %d %d %d %d" % (dim, x, z, x + n, z + n))
    rig.await_loaded(con, dim, x, z, x + n, z + n, timeout=120)
    return {(p["x"], p["z"]): p for p in plans if p.get("scattered")}


class Unit:
    """One chunk of a unit, with its blocks counted on demand in its own column."""

    def __init__(self, con, dim, pos, plan):
        self.con, self.dim, self.pos, self.plan = con, dim, pos, plan
        self.q = plan["rotation"] // 90
        self.name = plan["id"].split(":")[1]

    def column(self, cell):
        return self.pos[0] * 16 + cell[0], self.pos[1] * 16 + cell[1]

    def count(self, block, cell):
        x, z = self.column(cell)
        return rig.count(self.con, self.dim, block, (x, LOW, z, x, HIGH, z), (DEST, LOW, DEST))

    def lowest(self, block, cell):
        x, z = self.column(cell)
        return rig.lowest(self.con, self.dim, block, x, z, LOW, HIGH, (DEST, LOW, DEST))

    def under(self, block, cell):
        """The block beneath the lowest `block` of a column."""
        y = self.lowest(block, cell)
        if y is None:
            return None
        x, z = self.column(cell)
        reply = json.loads(self.con.command("execute in %s run lcdev json lcdev look %d %d %d %d %d %d sunder"
                                            % (self.dim, x, y - 1, z, x, y - 1, z)))
        return sorted(reply["data"]["counts"])

    def command_at(self, cell):
        y = self.lowest("minecraft:command_block", cell)
        if y is None:
            return None
        reply = self.con.command("execute in %s run data get block %d %d %d Command"
                                 % (self.dim, self.column(cell)[0], y, self.column(cell)[1]))
        m = re.search(r'"(.*)"', reply)
        return m.group(1) if m else reply

    def unjoined(self, cell, sides):
        """The panes of a column not joined to one of `sides` where no leaves stand on it: (y, side)."""
        x, z = self.column(cell)
        found, y = [], self.lowest(PANE, cell)
        while self.block(x, y, z, PANE):
            for side in sides:
                dx, dz = STEP[side]
                if self.block(x, y, z, "%s[%s=false]" % (PANE, side)) \
                        and not self.block(x + dx, y, z + dz, "#minecraft:leaves"):
                    found.append((y, side))
            y += 1
        return found

    def block(self, x, y, z, block):
        return "passed" in self.con.command("execute in %s if block %d %d %d %s" % (self.dim, x, y, z, block)).lower()

    def turn_of(self, block, cell):
        """Which turns the blocks support: position of `block`, written at `cell`."""
        return [q for q in range(4) if self.count(block, at(q, *cell))]

    def faces(self, block, cell, q):
        """Which way `block`, written at `cell`, faces where it stands after q turns."""
        return [s for s in SIDES if self.count("%s[facing=%s]" % (block, s), at(q, *cell))]

    def __repr__(self):
        return "%s at %s" % (self.name, self.pos)


def generate(boot, variants):
    install(variants)
    with rig.server() as (con, log):
        for dim in (CITY, OVERWORLD):
            con.command("execute in %s run forceload add %d %d" % (dim, DEST, DEST))
            rig.await_loaded(con, dim, DEST, DEST, DEST, DEST)
        field, roads = [], []
        for bx in range(FIELD):
            for bz in range(FIELD):
                field += [Unit(con, CITY, k, p) for k, p in look(con, CITY, bx, bz).items()]
        for i in range(ROADS):
            roads += [Unit(con, OVERWORLD, k, p) for k, p in look(con, OVERWORLD, 2 + i % 6, i // 6).items()]
        print("  units: %d chunks away from roads; overworld %d, of which %d beside a highway"
              % (len(field), len(roads), sum(1 for u in roads if u.plan["nearhighway"])))
        cases(field, roads, variants)
        STOOD[boot] = {u.pos: u.name for u in field if u.name not in TURNED_FOOTPRINT}
        SAME[boot] = {u.pos: (u.lowest(CORNER, (0, 0)), u.faces(CORNER, (0, 0), 0), u.faces(STAIR, (3, 0), 0),
                              u.count("minecraft:lime_wool", (4, 4)), u.count("minecraft:white_concrete", (8, 8)))
                      for u in field if u.name == "s_none"}
        GROUND[boot] = {u.pos: (u.count(UNDER, (0, 0)), u.under(UNDER, (0, 0))) for u in field if u.name == "s_none"}
        faults = [line for line in log if "Exception" in line or "fault report" in line]
        for line in faults[:5]:
            print("  log: " + line[-200:])
        if faults and variants:
            fail("%d faults in the server's log" % len(faults))


# ------------------------------------------------------------------ the cases

COLUMNS, BARE = {}, {}   # by kind of unit
STOOD, SAME, GROUND = {}, {}, {}   # by boot: what stands where, the blocks of every s_none, the foot of its column
# Not square, so a turn changes which spot is drawn. s_copy names a file only the DevTool has.
TURNED_FOOTPRINT = ("s_multi", "s_over", "s_copy")


def of(units, name, **plan):
    found = [u for u in units if u.name == name and all(u.plan.get(k) == v for k, v in plan.items())]
    print("  %s%s: %d chunks" % (name, "".join(" %s=%s" % kv for kv in plan.items()), len(found)))
    if not found:
        fail("no %s %s to look at" % (name, plan or ""))
    return found


def expect(u, what, got, want):
    if got != want:
        fail("%r: %s is %s, wanted %s" % (u, what, got, want))


def stands(u, q, blocks=True):
    """The unit stands turned q quarters: named so, its corner there, and its blocks turned with it."""
    expect(u, "look's turn", u.q, q)
    expect(u, "the corner's turn", u.turn_of(CORNER, (0, 0)), [q])
    expect(u, "the corner's facing", u.faces(CORNER, (0, 0), q), [SIDES[q if blocks else 0]])
    expect(u, "the stair's facing", u.faces(STAIR, (3, 0), q), [SIDES[q]])


def columns(u, q, red, blocks=True):
    """The columns under it: where, which way and in which colour.

    A unit against a slope has none, where the ground at that corner already reaches it.
    """
    block, other = (UNDER_RED, UNDER) if red else (UNDER, UNDER_RED)
    expect(u, "a column of the other colour", u.turn_of(other, (0, 0)), [])
    stood = u.turn_of(block, (0, 0))
    if not stood:
        BARE.setdefault(u.name, []).append(u)
        return
    COLUMNS.setdefault(u.name, []).append(u)
    expect(u, "the column's turn", stood, [q])
    expect(u, "the column's facing", u.faces(block, (0, 0), q), [SIDES[q if blocks else 0]])


def colour(u, q, red):
    """Its wool from the building's or file's skin, its concrete from the part's entry."""
    expect(u, "look's skin", u.plan.get("skin"), "red" if red else None)
    for cell, kind in (((4, 4), "wool"), ((6, 4), "concrete")):
        got = [c for c in ("red", "lime") if u.count("minecraft:%s_%s" % (c, kind), at(q, *cell))]
        expect(u, "its " + kind, got, ["red" if red else "lime"])


def halves(units, q_of, colours=("cyan", "purple")):
    """Each pair of chunks of a 2 by 1 multibuilding: the first, whole where the second stands where a turn puts it."""
    side, found = {}, []
    for u in units:
        marks = [c for c in colours if any(u.count(GLAZED % c, at(q, 8, 8)) for q in range(4))]
        expect(u, "one half of the pair", len(marks), 1)
        side[u.pos] = (marks or [None])[0]
    by_pos = {u.pos: u for u in units}
    for u in units:
        if side[u.pos] != colours[0]:
            continue
        dx, dz = ((1, 0), (0, 1), (-1, 0), (0, -1))[q_of(u)]
        other = by_pos.get((u.pos[0] + dx, u.pos[1] + dz))
        if other is None and not all(0 <= c < FIELD * BOX for c in (u.pos[0] + dx, u.pos[1] + dz)):
            continue        # over the edge of what was looked at
        if other is None or side[other.pos] != colours[1]:
            fail("%r, turned %d: its other half is not at +%d, +%d" % (u, q_of(u) * 90, dx, dz))
        else:
            found.append((u, other))
    print("  whole pairs: %d" % len(found))
    if not found:
        fail("no whole pair to look at")
    return found


def cases(field, roads, on):
    COLUMNS.clear()
    BARE.clear()
    for u in of(field, "s_turn"):                                                        # 1
        q = 1 if on else 0
        stands(u, q)
        columns(u, q, False)
        expect(u, "both floors", u.count(CORNER, at(q, 0, 0)), 2)
        expect(u, "parts2", u.turn_of(SECOND, (0, 15)), [q])
        expect(u, "the keep_facing block", u.faces(KEPT_FACING, (5, 0), q), ["north"])
        expect(u, "the command", u.command_at(at(q, 2, 2)), TURNED_COMMAND if on else COMMAND)
    for u in of(field, "s_off"):                                                         # 2
        stands(u, 0)
        columns(u, 0, False)
    for u in of(field, "s_own"):                                                         # 3
        stands(u, 2 if on else 0)
        colour(u, 2 if on else 0, on)
        columns(u, 2 if on else 0, on)
    q = 1 if on else 0                                                                   # 4
    pairs = of(field, "s_multi")
    for u in pairs:
        stands(u, q)
    pairs = halves(pairs, lambda u: q)
    joined = [u.count("%s[%s=true]" % (PANE, SIDES[1 + q]), at(q, 15, 5)) for u, _ in pairs]
    print("  the pane between joined in %d" % sum(joined))
    if on and sum(joined) != len(pairs):
        fail("s_multi: %d of %d panes at the edge are not joined to the other half"
             % (len(pairs) - sum(joined), len(pairs)))
    q = 3 if on else 0
    skins = set()
    for u, other in halves(of(field, "s_over"), lambda u: q):
        for one in (u, other):
            stands(one, q)
            expect(one, "look's skin", one.plan.get("skin"), u.plan.get("skin"))
            expect(one, "its wool", [c for c in ("red", "lime") if one.count("minecraft:%s_wool" % c, at(q, 4, 4))],
                   ["red" if u.plan.get("skin") == "red" else "lime"])
        skins.add(u.plan.get("skin"))
    print("  s_over skins: %s" % sorted(map(str, skins)))
    if skins != ({"red", "base"} if on else {None}):
        fail("s_over wears %s" % skins)
    for u in of(field, "s_skin"):                                                        # 5
        stands(u, 0)
        colour(u, 0, on)
        columns(u, 0, on)
    for u in of(field, "s_bare") + of(field, "s_rotatable"):                             # 6, 7
        stands(u, 0)
        colour(u, 0, False)
        columns(u, 0, False)
    turns = set()
    for u in of(field, "s_any"):                                                         # 8
        stands(u, u.q)
        turns.add(u.q)
    print("  s_any turns: %s" % sorted(turns))
    if (len(turns) > 1) != on:
        fail("s_any took the turns %s" % sorted(turns))
    panes = 0
    for u in of(field, "s_keep"):                                                        # 9
        q = 1 if on else 0
        stands(u, q)
        joined = "[north=true,south=true]" if on else "[east=true,west=true]"
        expect(u, "a joined pane", u.count(PANE + joined, at(q, 4, 5)), 1 if on else 0)
        under, kept = u.count(PANE, at(q, 6, 0)), u.count(PANE + joined, at(q, 6, 0))
        panes += under
        if on and kept != under:
            # The game reshapes whatever a tree's leaves grow against, after Lost Cities is done.
            bare = u.unjoined(at(q, 6, 0), ("north", "south"))
            print("  %r: %d of %d panes in the column lost a side, %d of them not to a tree"
                  % (u, under - kept, under, len(bare)))
            expect(u, "panes in the column that lost a side with no leaves there", bare, [])
        elif not on and under and kept == under:
            fail("%r: Lost Cities kept the column's panes by itself" % u)
    print("  panes in columns: %d" % panes)
    if not panes:
        fail("no column of panes to look at")
    for u in of(field, "s_small"):                                                       # 10
        stands(u, 2 if on else 0)
    for u in of(field, "s_lost"):                                                        # 15
        stands(u, 0)
        expect(u, "its wool", [c for c in ("red", "lime") if u.count("minecraft:%s_wool" % c, (4, 4))],
               ["red" if on else "lime"])
    copies = [u for u in field if u.name == "s_copy"]                                    # 16
    if on:
        for pair in halves(of(field, "s_copy"), lambda u: 3):
            for u in pair:
                stands(u, 3)
    elif copies:
        fail("Lost Cities stood a multibuilding it has no file for: %s" % copies)
    for pair in halves(of(field, "s_named"), lambda u: 0):
        for u in pair:
            stands(u, 0)
    for u in of(field, "s_none"):                                                        # 11
        stands(u, 0)
        colour(u, 0, False)
        columns(u, 0, False)

    for u in of(roads, "h_both", nearhighway=True):                                      # 12
        stands(u, 0)
    for u in of(roads, "h_both", nearhighway=False):
        stands(u, 1 if on else 0)
    for name in ("h_pair", "h_half"):                                                    # 17
        seen = set()
        for u, other in halves(of(roads, name), lambda u: u.q):
            for one in (u, other):
                stands(one, u.q, blocks=on)
                columns(one, u.q, on and one is u, blocks=on)
            seen.add(u.q)
        print("  %s turns: %s" % (name, sorted(seen)))
        if not seen - {0}:
            fail("Lost Cities turned no %s to face a road, so its turn is untested" % name)
    for name in ("h_skin", "h_plain"):                                                   # 13, 14
        seen = set()
        for u in of(roads, name):
            ours = on and name == "h_skin"
            stands(u, u.q, blocks=ours)
            colour(u, u.q, ours)
            columns(u, u.q, ours, blocks=ours)
            seen.add(u.q)
        print("  %s turns: %s" % (name, sorted(seen)))
        if not seen - {0}:
            fail("Lost Cities turned no %s to face a road, so its turn is untested" % name)
    for name in sorted(set(COLUMNS) | set(BARE)):
        stood, bare = len(COLUMNS.get(name, [])), len(BARE.get(name, []))
        print("  columns under %s: %d, %d against a slope" % (name, stood, bare))
        if stood <= bare:
            fail("%s: %d units with no column under them" % (name, bare))


# ------------------------------------------------------------------ running

rig.borrow(LC_CONFIG, MOD_CONFIG, scratch=[WORLD])
rig.install(SERVER, JAR)
print("jar: %s" % os.path.basename(JAR))
for number, switch in enumerate((True,) if QUICK else (False, False) if TWICE else (True, False)):
    print("variants = %s" % switch)
    started = time.time()
    generate(number, switch)
    print("  %d seconds" % (time.time() - started))
if not QUICK:                                                                            # 11
    print("the same in both boots: %d units, %d of them s_none" % (len(STOOD[0]), len(SAME[0])))
    if STOOD[0] != STOOD[1]:
        fail("units stand elsewhere in the other boot: %s" % sorted(set(STOOD[0].items()) ^ set(STOOD[1].items()))[:6])
    for pos in SAME[0]:
        if SAME[0][pos] != SAME[1].get(pos):
            fail("s_none at %s: %s first, %s second" % (pos, SAME[0][pos], SAME[1].get(pos)))
        if GROUND[0][pos] != GROUND[1].get(pos):
            print("  the ground under s_none at %s: %s first, %s second" % (pos, GROUND[0][pos], GROUND[1].get(pos)))
print("FAILED: %d" % len(failures) if failures else "every case holds")
sys.exit(1 if failures else 0)
