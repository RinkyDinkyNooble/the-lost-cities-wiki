#!/usr/bin/env python3
"""The whole loop a program runs, through `agent/lcdev.py` and nothing else.

    python mod/tools/check-agent.py

Needs the wiki's test rig, the same way the other server checks do.

Every step below is the driver's own command line, started as a separate process
the way a program would start it, and judged by what it prints and its exit code.
The server is started and stopped by the driver too. What it asserts:

  1. **`start`, `status` and `stop` manage the server**, and each says what it did.

  2. **`cmd` and `at` answer with the reply as JSON**, exit 0 when the command
     worked and 1 when it did not.

  3. **`/lcdev profile set` puts a key in the pack's profile**, refuses a key Lost
     Cities does not have and a value that is not the key's type, and the export
     files the key under its own section.

  4. **`verify` goes from an exported pack to a generated city in one call**: it
     installs the pack, restarts, and reports each building chosen, with a sample
     that was generated and holds the building's own block, and no faults. A
     multibuilding is reported whole, across its chunks, and a building no city
     style names is listed as never chosen.

  5. **The box `verify` hands back can be looked at**, and holds that block.

  6. **A pack that faults when generated is reported as faulting**, with the chunk
     and the reason, and `verify` exits 1.

  7. **`uninstall` puts the Lost Cities config back** byte for byte.

  8. **A command too long for RCON is refused**, not sent.

  9. **`start` refuses when another program holds the game port**, and names the
     port.

 10. **A server that answers RCON and does not hold this world is not this one.**
     Nothing is sent to it, and `start` refuses for the RCON port it holds.

 11. **A port taken after `start` looked is still the reason given.** With the
     game port taken the server's own "failed to bind" is in the reply. With the
     RCON port taken the server that came up unreachable is ended, and another
     server answering on that port is not taken for it.

 12. **`--port` and `--rcon-port` give the server its ports**, written into
     `server.properties` by `start`.

Inside 4 and 5b: **the samples of a building cover its heights**, one of each
before a second of any, and `samples=` asks for more of them.
"""
import atexit
import io
import json
import os
import shutil
import socket
import struct
import subprocess
import sys
import threading
import time

sys.path.insert(0, "testrig")
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
import rig  # noqa: E402
from rig import fail, failures  # noqa: E402

SERVER = rig.SERVER
JAR = rig.jar()
DRIVER = os.path.join("agent", "lcdev.py")
WORLD = os.path.join(SERVER, "world")
CONFIG = os.path.join(SERVER, "config", "lostcitiesdevtool")
LC_CONFIG = os.path.join(SERVER, "config", "lostcities")
KEPT_CONFIG = LC_CONFIG + ".kept"
PACK = "agentpack"
NS = "agentns"
CITY = "lostcities:lostcity"
TOWER = "building/1x1/0"
ORPHAN = "building/1x1/1"
HALL = "multibuilding/2x1/0"
STREET = "street/all/0"


def lcdev(*args, timeout=900):
    """Run the driver. Returns (exit code, what it printed as an object)."""
    done = subprocess.run([sys.executable, DRIVER, "--server", SERVER, "--java",
                           rig.java(), *args], capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=timeout)
    try:
        return done.returncode, json.loads(done.stdout)
    except ValueError:
        fail("`lcdev.py %s` did not print JSON: %r %r"
             % (" ".join(args)[:60], done.stdout[:200], done.stderr[-300:]))
        return done.returncode, {"ok": None, "data": {}, "failures": []}


def cmd(*words):
    return lcdev("cmd", *words)[1]


def why(reply):
    return " ".join("%s %s %s" % (f.get("subject"), f.get("where"), f.get("fix"))
                    for f in reply.get("failures", []))


# The Lost Cities config belongs to the rig, and `verify` rewrites it.
if os.path.isdir(KEPT_CONFIG):
    shutil.rmtree(KEPT_CONFIG)
if os.path.isdir(LC_CONFIG):
    shutil.copytree(LC_CONFIG, KEPT_CONFIG)


PROPERTIES = os.path.join(SERVER, "server.properties")
KEPT_PROPERTIES = io.open(PROPERTIES, "rb").read()


def restore():
    """Stop the server this started and put the rig back, whatever happened."""
    try:
        lcdev("stop", timeout=300)
    except Exception as e:  # noqa: BLE001
        print("could not stop the server: %r" % e)
    # Case 12 has the driver write other ports into the rig's own file.
    io.open(PROPERTIES, "wb").write(KEPT_PROPERTIES)
    jar = globals().get("dest")
    if jar and os.path.isfile(jar):
        os.remove(jar)
    if os.path.isdir(KEPT_CONFIG):
        if os.path.isdir(LC_CONFIG):
            shutil.rmtree(LC_CONFIG)
        shutil.move(KEPT_CONFIG, LC_CONFIG)
        print("\nstopped the server, removed the jar and put the rig's Lost "
              "Cities config back")


atexit.register(restore)
for path in (WORLD, os.path.join(CONFIG, "exports", PACK),
             os.path.join(CONFIG, "schematics"), os.path.join(CONFIG, "scripts"),
             os.path.join(CONFIG, "views")):
    if os.path.isdir(path):
        shutil.rmtree(path)
dest = rig.install(SERVER, JAR)
os.makedirs(os.path.join(CONFIG, "schematics"))
os.makedirs(os.path.join(CONFIG, "scripts"))
# A tower nothing else in the game builds: gold walls round an emerald core, and a
# diamond roof two blocks thick. Fourteen high, so the roof is a level of its own
# that stops short of six.
io.open(os.path.join(CONFIG, "schematics", "tower.json"), "w", encoding="utf-8",
        newline="\n").write(json.dumps({
            "palette": {"#": "minecraft:gold_block", "e": "minecraft:emerald_block",
                        "d": "minecraft:diamond_block"},
            "layers": [["#" * 16] + ["#" + "." * 6 + "ee" + "." * 6 + "#"] * 14
                       + ["#" * 16]] + [0] * 11 + [["d" * 16] * 16, 12],
        }) + "\n")
# A hall two chunks wide, in a block the tower does not use.
io.open(os.path.join(CONFIG, "schematics", "hall.json"), "w", encoding="utf-8",
        newline="\n").write(json.dumps({
            "palette": {"#": "minecraft:lapis_block"},
            "layers": [["#" * 32] + ["#" + "." * 30 + "#"] * 14 + ["#" * 32]]
            + [0] * 11,
        }) + "\n")
io.open(os.path.join(CONFIG, "scripts", "road.txt"), "w", encoding="utf-8",
        newline="\n").write("fill ~ ~ ~ ~15 ~ ~15 minecraft:stone_bricks\n")
print("fresh world, jar installed: %s\n" % os.path.basename(JAR))

# -------------------------------------------------------------------- 1
print("1. start, status and stop")
code, reply = lcdev("status")
if reply.get("running") is not False:
    fail("the fixture is wrong: a server was already running")
code, reply = lcdev("start")
print("   start: exit %d, %s" % (code, reply))
if code != 0 or reply.get("started") is not True:
    fail("the driver did not start the server")
if lcdev("status")[1].get("running") is not True:
    fail("status does not see the server the driver started")
if lcdev("start")[1].get("started") is not False:
    fail("a second start did not say the server was already running")

# -------------------------------------------------------------------- 2
print("2. cmd and at answer as JSON, with an exit code")
cmd("lcdev workshop build")
code, reply = lcdev("cmd", "lcdev", "workshop", "rows")
print("   rows: exit %d, ok %s, %d rows" % (code, reply.get("ok"),
                                            len(reply["data"].get("rows", []))))
if code != 0 or reply.get("ok") is not True or not reply["data"].get("rows"):
    fail("`cmd lcdev workshop rows` did not answer with the catalogue")
code, reply = lcdev("at", TOWER, "lcdev", "workshop", "here")
if code != 0 or reply["data"].get("plot", {}).get("id") != TOWER:
    fail("`at` did not run the command on the plot it named")
code, reply = lcdev("at", "building/1x1/99999", "lcdev", "plot", "get")
print("   missing plot: exit %d, ok %s" % (code, reply.get("ok")))
if code != 1 or reply.get("ok") is not False:
    fail("a command that failed did not exit 1")

# -------------------------------------------------------------------- 3
print("3. profile set, and a pack built by command")
# Refusals first, so that a build which wrongly takes one has it written over by
# the right value below and the rest of the check still runs.
for key, value, wants in (("railwaysEnabled", "yes", "true or false"),
                          ("cityChance", "high", "a number"),
                          ("highwayDistanceMask", "1.5", "a whole number")):
    reply = cmd("lcdev profile set %s %s" % (key, value))
    print("   %s %s: %s" % (key, value, why(reply)[:90]))
    if reply.get("ok") is not False or wants not in why(reply):
        fail("profile set %s %s was not refused for its type" % (key, value))
for key, value in (("cityChance", "1.0"), ("buildingChance", "1.0"),
                   ("highwayDistanceMask", "0"), ("railwaysEnabled", "false"),
                   ("ruinChance", "0.0"), ("explosionChance", "0.0"),
                   ("miniExplosionChance", "0.0"), ("generateLoot", "false")):
    reply = cmd("lcdev profile set %s %s" % (key, value))
    if reply.get("ok") is not True:
        fail("profile set %s was refused: %s" % (key, why(reply)))
reply = cmd("lcdev profile set citychance 1.0")
if reply.get("ok") is not False or "not a profile key" not in why(reply):
    fail("a key Lost Cities does not have was accepted into the profile")
held = cmd("lcdev profile")["data"].get("profile", {})
print("   profile: %s" % held)
if held.get("cityChance") != 1.0 or held.get("railwaysEnabled") is not False \
        or held.get("highwayDistanceMask") != 0 or len(held) != 8:
    fail("the profile does not hold the eight keys as their own types")
for words in ("lcdev plot set namespace " + NS, "lcdev plot set worldStyle main",
              "lcdev plot set packName Agent test"):
    lcdev("at", "core", words)
reply = lcdev("at", TOWER, "lcdev schem place tower.json")[1]
if reply.get("ok") is not True:
    fail("the tower was not placed: %s" % why(reply))
for words in ("lcdev plot set name tower", "lcdev plot set citystyles mycity",
              "lcdev plot set factor 1.0"):
    lcdev("at", TOWER, words)
# A second building no city style names: in the pack, and never chosen.
lcdev("at", ORPHAN, "lcdev schem place tower.json")
for words in ("lcdev plot set name orphan", "lcdev plot set factor 1.0"):
    lcdev("at", ORPHAN, words)
# And a multibuilding, on a row that has no plots until it is grown.
cmd("lcdev workshop grow multibuilding/2x1 1")
reply = lcdev("at", HALL, "lcdev schem place hall.json")[1]
print("   hall: placed %s, settings %s" % (reply["data"].get("placed"),
                                           reply["data"].get("settings")))
if reply.get("ok") is not True:
    fail("the hall was not placed on a multibuilding plot: %s" % why(reply))
for words in ("lcdev plot set name hall", "lcdev plot set citystyles mycity",
              "lcdev plot set factor 1.0"):
    lcdev("at", HALL, words)
lcdev("at", STREET, "lcdev script road.txt")
for words in ("lcdev plot set name road_all", "lcdev plot set height 6",
              "lcdev plot set citystyles mycity"):
    lcdev("at", STREET, words)
reply = cmd("lcdev export %s -f" % PACK)
print("   export: ok %s, buildings %s, parts %s, warnings %s" % (
    reply.get("ok"), reply["data"].get("buildings"), reply["data"].get("parts"),
    reply.get("warnings")))
if reply.get("ok") is not True:
    fail("the pack did not export: %s" % why(reply))
profile = os.path.join(CONFIG, "exports", PACK, "profile", PACK + ".json")
written = json.load(io.open(profile, encoding="utf-8")) if os.path.isfile(
    profile) else {}
print("   profile file sections: %s" % sorted(written))
if written.get("cities", {}).get("cityChance") != 1.0 \
        or written.get("explosions", {}).get("explosionChance") != 0.0:
    fail("the exported profile does not carry the keys under their sections")

# -------------------------------------------------------------------- 4
print("4. verify: installed, restarted, generated")
before = io.open(os.path.join(LC_CONFIG, "common.toml"), encoding="utf-8").read() \
    if os.path.isfile(os.path.join(LC_CONFIG, "common.toml")) else None
code, reply = lcdev("verify", PACK, "10")
data = reply.get("data", {})
ours = [b for b in data.get("buildings", []) if b.get("id") == NS + ":tower"]
sample = ours[0]["samples"][0] if ours and ours[0].get("samples") else {}
print("   verify: exit %d, ok %s, profile %s, %s city chunks, %s with a building"
      % (code, reply.get("ok"), data.get("profile"), data.get("cityChunks"),
         data.get("buildingChunks")))
print("   tower: %s chunks, sample %s" % (
    ours[0].get("chunks") if ours else None,
    {k: sample.get(k) for k in ("chunkX", "chunkZ", "floors", "groundY",
                                "generated", "blocks")}))
print("   sample counts: %s" % sample.get("counts"))
print("   faults %s, plan faults %s, never chosen %s" % (
    len(data.get("faults", [])), len(data.get("planFaults", [])),
    data.get("neverChosen")))
if code != 0 or reply.get("ok") is not True:
    fail("verify of a pack that generates did not succeed: %s" % why(reply))
if data.get("profile") != PACK or data.get("dimension") != CITY:
    fail("verify did not run in the test dimension on the pack's profile")
if reply.get("installed", {}).get("namespaces") != [NS]:
    fail("install did not find the pack's namespace")
if not ours or not ours[0].get("chunks"):
    fail("the tower was not chosen for any chunk of the square")
if ours and (sample.get("generated") is not True or not sample.get(
        "counts", {}).get("minecraft:gold_block")):
    fail("the generated sample of the tower holds no gold block")
# Built as two levels of gold and a roof. A roof exported as an alternative for
# the top level would generate in place of the upper gold level, or not at all.
roof = sample.get("counts", {}).get("minecraft:diamond_block", 0)
print("   tower as generated: floors %s, gold %s of %d, roof %s of %d" % (
    sample.get("floors"), sample.get("counts", {}).get("minecraft:gold_block"),
    12 * 60, roof, 2 * 256))
if ours and sample.get("floors") != 2:
    fail("the tower, 14 high, was not generated as three levels: floors %s"
         % sample.get("floors"))
if ours and (roof != 2 * 256 or sample.get("counts", {}).get(
        "minecraft:gold_block", 0) < 12 * 60 - 60):
    fail("the tower did not generate with both its gold levels and its roof")
if data.get("faults") or data.get("planFaults"):
    fail("a pack that generates reported faults: %s" % data.get("faults")[:1])
if data.get("neverChosen") != [NS + ":orphan"]:
    fail("the building no city style names is not the one listed as never "
         "chosen: %s" % data.get("neverChosen"))
halls = [m for m in data.get("multibuildings", []) if m.get("id") == NS + ":hall"]
whole = halls[0]["samples"][0] if halls and halls[0].get("samples") else {}
print("   hall: placed whole %s times, sample %s, counts %s" % (
    halls[0].get("chunks") if halls else None,
    {k: whole.get(k) for k in ("chunkX", "chunkZ", "chunksX", "chunksZ")},
    whole.get("counts")))
if not halls:
    fail("the two chunk hall was not placed anywhere in the square")
elif (whole.get("chunksX"), whole.get("chunksZ")) != (2, 1) or whole.get(
        "counts", {}).get("minecraft:lapis_block", 0) < 12 * 92 // 2:
    fail("the generated hall is not two chunks of lapis: %s" % whole)
if ours and (sample.get("commandBlocks"), sample.get("commandBlocksRun")) != (0, 0):
    fail("a generated sample with no command block in it does not count 0 of "
         "them and 0 run: %s, %s" % (sample.get("commandBlocks"),
                                     sample.get("commandBlocksRun")))


def uncovered(buildings, most):
    """The buildings whose samples repeat a height while another went unsampled."""
    out = []
    for b in buildings:
        sampled = {s.get("floors") for s in b.get("samples", [])}
        if len(sampled) < min(most, len(b.get("floors", [])), b.get("chunks", 0)):
            out.append((b.get("id"), b.get("floors"), sorted(sampled)))
    return out


# Lost Cities' own buildings come in many heights, and the city mixes them in.
several = [b for b in data.get("buildings", []) if len(b.get("floors", [])) > 1]
missed = uncovered(data.get("buildings", []), 3)
print("   buildings met at more than one height: %d of %d, the tallest spread %s"
      % (len(several), len(data.get("buildings", [])),
         max((b.get("floors") for b in several), key=len, default=None)))
print("   whose three samples leave a height out while repeating one: %s"
      % missed[:3])
if len(several) < 3:
    fail("the fixture is wrong: fewer than three buildings came in more than "
         "one height, so nothing shows what the samples cover")
if missed:
    fail("the samples of %d buildings repeat a height and leave another out: %s"
         % (len(missed), missed[:2]))
if ours and ours[0].get("variants") != 1:
    fail("the tower is built one way and its variants are %s"
         % ours[0].get("variants"))

# -------------------------------------------------------------------- 5
print("5. the box verify hands back can be looked at")
if sample.get("look"):
    reply = cmd("execute in %s run %s" % (CITY, sample["look"]))
    gold = reply["data"].get("counts", {}).get("minecraft:gold_block", 0)
    sheet = reply["data"].get("images", {}).get("sheet", "")
    print("   look: ok %s, size %s, gold %s, sheet %s" % (
        reply.get("ok"), reply["data"].get("size"), gold, os.path.basename(sheet)))
    if reply.get("ok") is not True or not gold or not os.path.isfile(sheet):
        fail("looking at the generated tower found no gold or drew no picture")
    # The workshop's tower has 60 gold a layer on twelve layers. What generated
    # is that building and not a few stray blocks.
    if gold < 12 * 60 // 2:
        fail("the generated tower holds %d gold blocks of the %d built"
             % (gold, 12 * 60))
else:
    fail("verify gave no box to look at")
# A run generates the first chunk of each building and no more, so the tower's
# other samples were not generated. Each still has a box, and looking is what
# generates it.
later = [s for s in (ours[0]["samples"][1:] if ours else [])
         if s.get("generated") is False]
print("   samples of the tower not generated: %d, with a box: %d"
      % (len(later), sum(1 for s in later if s.get("look"))))
if not later or not all(s.get("look") for s in later):
    fail("a sample that was not generated has no box to look at")
else:
    reply = cmd("execute in %s run %s" % (CITY, later[0]["look"]))
    if not reply["data"].get("counts", {}).get("minecraft:gold_block"):
        fail("looking at a sample that was not generated found no tower")

# ------------------------------------------------------------------- 5b
print("5b. survey: a pack already in place, a centre, a building asked for")
code, reply = lcdev("survey", CITY, "4", "centre=40,40", NS, NS + ":tower",
                    NS + ":orphan", "samples=5")
data = reply.get("data", {})
most = max((len(b.get("samples", [])) for b in data.get("buildings", [])),
           default=0)
print("   samples=5: the most samples of one building %d, heights left out %s"
      % (most, uncovered(data.get("buildings", []), 5)[:2]))
if most != 5:
    fail("samples=5 gave a building %d samples at most" % most)
if uncovered(data.get("buildings", []), 5):
    fail("with samples=5 a building's samples still repeat a height and leave "
         "another out")
refused = lcdev("survey", CITY, "4", "samples=9")
if refused[0] != 1 or "samples" not in why(refused[1]):
    fail("samples=9 was not refused")
print("   survey: exit %d, centre %s,%s, %s chunks, never chosen %s of them, "
      "asked for and not chosen %s" % (
          code, data.get("centreChunkX"), data.get("centreChunkZ"),
          data.get("chunks"), data.get("neverChosenCount"),
          data.get("namedNotChosen")))
if "installed" in reply or lcdev("status")[1].get("running") is not True:
    fail("survey installed something or stopped the server")
if (data.get("centreChunkX"), data.get("centreChunkZ"), data.get("chunks")) != (
        40, 40, 81):
    fail("survey did not look at the nine by nine chunks round 40, 40")
if data.get("namedNotChosen") != [NS + ":orphan"]:
    fail("a building asked for by name and never chosen was not said to be")
if data.get("neverChosenCount") != len(data.get("neverChosen", [])) or not data.get(
        "neverChosenCount"):
    fail("the count of buildings never chosen is not the length of their list")

# -------------------------------------------------------------------- 6
print("6. a pack that faults when generated")
lcdev("stop")
part = os.path.join(CONFIG, "exports", PACK, "data", NS, "lostcities", "parts",
                    "tower_f0.json")
if not os.path.isfile(part):
    fail("the fixture is wrong: no part file at %s" % part)
else:
    doc = json.load(io.open(part, encoding="utf-8"))
    # One character no palette defines, in the first row of the first slice.
    doc["slices"][0][0] = "Ω" + doc["slices"][0][0][1:]
    io.open(part, "w", encoding="utf-8", newline="\n").write(json.dumps(doc))
    code, reply = lcdev("verify", PACK, "6")
    data = reply.get("data", {})
    faults = data.get("faults", []) + data.get("planFaults", [])
    print("   verify: exit %d, ok %s, %d faults, first %r" % (
        code, reply.get("ok"), len(faults),
        (faults[0].get("fault") if faults else None)))
    # Chunks that exist are never generated again, so the second pack is only
    # generated at all if the first city was moved out of the way.
    aside = reply.get("installed", {}).get("oldCityMovedTo")
    if not aside or not os.path.isdir(aside):
        fail("the city generated by the first verify was not moved aside for "
             "the second: %s" % aside)
    if code != 1 or reply.get("ok") is not False or not faults:
        fail("a part with an undefined character did not make verify fail")
    elif "chunkX" not in faults[0] or "palette" not in str(faults[0].get("fault")):
        fail("the fault does not name its chunk and its reason: %r" % faults[0])

# -------------------------------------------------------------------- 7
print("7. uninstall puts the Lost Cities config back")
lcdev("stop")
code, reply = lcdev("uninstall")
after = io.open(os.path.join(LC_CONFIG, "common.toml"), encoding="utf-8").read() \
    if os.path.isfile(os.path.join(LC_CONFIG, "common.toml")) else None
print("   uninstall: %s, config the same as before verify: %s" % (reply,
                                                                 after == before))
if reply.get("restored") is not True or after != before:
    fail("uninstall did not put common.toml back as it was")

# -------------------------------------------------------------------- 8
print("8. a command too long for RCON")
lcdev("start")
code, reply = lcdev("cmd", "say " + "x" * 1500, timeout=120)
print("   long command: exit %d, %s" % (code, why(reply)[:80]))
if code != 1 or "1400" not in why(reply):
    fail("a 1500 byte command was not refused with the limit")
if lcdev("status")[1].get("running") is not True:
    fail("the server did not survive the refusal")
code, reply = lcdev("stop")
if code != 0 or lcdev("status")[1].get("running") is not False:
    fail("the driver did not stop the server")

# -------------------------------------------------------------------- 9
print("9. a game port another program holds")
port = 25565
for line in io.open(os.path.join(SERVER, "server.properties"), encoding="utf-8"):
    if line.startswith("server-port="):
        port = int(line.split("=", 1)[1])
holder = socket.socket()
try:
    holder.bind(("0.0.0.0", port))
    holder.listen(1)
except OSError as e:
    fail("the fixture is wrong: port %d could not be held: %s" % (port, e))
began = time.time()
code, reply = lcdev("start", timeout=600)
took = time.time() - began
holder.close()
print("   start: exit %d in %d seconds, %s" % (code, took, why(reply)[:110]))
if code != 1:
    fail("a start with the game port held did not exit 1")
if "port %d" % port not in why(reply):
    fail("a start with the game port held does not give the port as the reason")
if lcdev("status")[1].get("running") is not False:
    fail("a server is running after a start that was refused")
guarded = code == 1 and "port %d" % port in why(reply)

# ------------------------------------------------------------------- 10
print("10. another server on the same RCON port and password")


class OtherServer(threading.Thread):
    """RCON as a second server would answer it: any password is right, every
    command is answered, and what was asked is kept."""

    def __init__(self, port):
        super().__init__(daemon=True)
        self.asked = []
        self.listener = socket.socket()
        self.listener.bind(("0.0.0.0", port))
        self.listener.listen(5)

    def run(self):
        while True:
            try:
                con, _ = self.listener.accept()
            except OSError:
                return
            threading.Thread(target=self.serve, args=(con,), daemon=True).start()

    def serve(self, con):
        try:
            while True:
                packet = b""
                while len(packet) < 4 or len(packet) < 4 + struct.unpack(
                        "<i", packet[:4])[0]:
                    chunk = con.recv(4096)
                    if not chunk:
                        return
                    packet += chunk
                pid, kind = struct.unpack("<ii", packet[4:12])
                if kind == 2:
                    self.asked.append(packet[12:-2].decode("utf8", "replace"))
                body = struct.pack("<ii", pid, 2 if kind == 3 else 0) + b"ok\x00\x00"
                con.sendall(struct.pack("<i", len(body)) + body)
        except OSError:
            pass
        finally:
            con.close()


rcon_port = 25575
for line in io.open(os.path.join(SERVER, "server.properties"), encoding="utf-8"):
    if line.startswith("rcon.port="):
        rcon_port = int(line.split("=", 1)[1])
other = OtherServer(rcon_port)
other.start()
code, reply = lcdev("status", timeout=120)
print("   status: exit %d, %s" % (code, reply))
if reply.get("running") is not False:
    fail("a server that does not hold this world was taken for this one")
code, reply = lcdev("cmd", "say", "hello", timeout=120)
print("   cmd: exit %d, %s" % (code, why(reply)[:110]))
print("   the other server was asked: %s" % other.asked)
if code != 1 or "another server" not in why(reply):
    fail("a command for this server was not refused when another answered")
if other.asked:
    fail("a command was sent to a server that does not hold this world: %s"
         % other.asked)
# With the port guard gone this start would launch a server that RCON cannot
# reach, so nothing here could stop it. Case 9 says whether the guard is there.
if guarded:
    code, reply = lcdev("start", timeout=600)
    print("   start: exit %d, %s" % (code, why(reply)[:110]))
    if code != 1 or "port %d" % rcon_port not in why(reply):
        fail("a start with the RCON port held was not refused with the port as "
             "the reason")
else:
    print("   start with the RCON port held: not run, the port guard is missing")
other.listener.close()

# ------------------------------------------------------------------- 11
print("11. a port taken after start looked")
# The driver as a module, with its look at the ports switched off, which is what
# a port taken a moment after the look amounts to. Should a start pass for one
# that worked while another server answers, this server is up with nothing able
# to reach it, so the process that started it ends it.
RACE = (
    "import json, sys\n"
    "sys.path.insert(0, 'agent')\n"
    "import lcdev\n"
    "lcdev.Server.held = staticmethod(lambda port: None)\n"
    "s = lcdev.Server(sys.argv[1], sys.argv[2])\n"
    "try:\n"
    "    out = s.start()\n"
    "    if out.get('started') and getattr(s, 'proc', None) is not None:\n"
    "        s.proc.kill()\n"
    "        s.proc.wait()\n"
    "except lcdev.Refused as e:\n"
    "    out = {'ok': False, 'why': str(e)}\n"
    "print(json.dumps(out))\n")


def race():
    done = subprocess.run([sys.executable, "-c", RACE, SERVER, rig.java()],
                          capture_output=True, text=True, encoding="utf-8",
                          errors="replace", timeout=900)
    try:
        return json.loads(done.stdout)
    except ValueError:
        fail("the driver as a module did not print JSON: %r %r"
             % (done.stdout[:200], done.stderr[-300:]))
        return {}


def let_go():
    """Wait for the world to be free of a server that was ended."""
    sys.path.insert(0, "agent")
    import lcdev as driver
    for _ in range(60):
        if not driver.Server(SERVER, rig.java()).locked():
            return
        time.sleep(2)
    fail("a server still holds the world two minutes after it was ended")


holder = socket.socket()
holder.bind(("0.0.0.0", port))
holder.listen(1)
began = time.time()
reply = race()
holder.close()
let_go()
print("   game port: %d seconds, %s" % (time.time() - began,
                                        str(reply.get("why"))[:150]))
if reply.get("ok") is not False or "could not open port %d" % port not in str(
        reply.get("why")):
    fail("a server that failed to bind its game port is not said to have: %s"
         % reply)
other = OtherServer(rcon_port)
other.start()
began = time.time()
reply = race()
let_go()
print("   RCON port: %d seconds, %s" % (time.time() - began,
                                        str(reply.get("why") or reply)[:150]))
print("   the other server was asked: %s" % other.asked)
if reply.get("started"):
    fail("a start passed for one that worked while another server answered on "
         "this one's RCON port")
if "port %d, this server's RCON port, was taken" % rcon_port not in str(
        reply.get("why")):
    fail("a server that could not open its RCON port is not said to have been "
         "started without it and ended: %s" % reply)
other.listener.close()
if lcdev("status")[1].get("running") is not False:
    fail("a server is running after two starts that could not open a port")

# ------------------------------------------------------------------- 12
print("12. ports by argument")
GAME, RCON = "25645", "25655"
for number in (GAME, RCON):
    probe = socket.socket()
    try:
        probe.bind(("0.0.0.0", int(number)))
    except OSError as e:
        fail("the fixture is wrong: port %s is taken: %s" % (number, e))
    finally:
        probe.close()
code, reply = lcdev("--port", GAME, "--rcon-port", RCON, "start", timeout=600)
written = io.open(PROPERTIES, encoding="utf-8").read()
print("   start: exit %d, %s" % (code, reply))
if code != 0 or (reply.get("port"), reply.get("rconPort")) != (int(GAME), int(RCON)):
    fail("a server given its ports by argument did not start on them")
if "server-port=%s\n" % GAME not in written or "rcon.port=%s\n" % RCON not in written:
    fail("start did not write the ports it was given into server.properties")
code, reply = lcdev("--rcon-port", RCON, "cmd", "lcdev", "workshop", "rows")
if code != 0 or reply.get("ok") is not True:
    fail("the server on the ports it was given does not answer there")
code, reply = lcdev("--port", "seventy", "status")
if code != 1 or "port number" not in why(reply):
    fail("a port that is not a number was not refused")
code, reply = lcdev("stop")
if code != 0 or reply.get("stopped") is not True:
    fail("the server on the ports it was given did not stop")

print("\n" + "=" * 72)
if failures:
    print("FAILED (%d)" % len(failures))
    for f in failures:
        print("  " + f)
    raise SystemExit(1)
print("the driver starts and stops the server, runs commands as JSON, and takes a "
      "pack from exported to generated and checked, faults included")
print("all checks passed")
