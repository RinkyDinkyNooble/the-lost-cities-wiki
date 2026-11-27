"""Repair 3.3, fixNeighbourLeak: how many chunk plans are still alive after generating.

    python mod/tools/check-neighbour-leak.py

Lost Cities 7.5.6 caches a chunk's plan only when structure avoidance knows its
answer. Each plan keeps its four neighbours in fields that are never cleared, so a
plan made while the answer was unknown stays alive through every plan that asked
for it. ABZA measured 551,996 plans for 7,573 chunks.

Two boots over the rig's own Lost Cities dimension (village avoidance on, Lost
Cities' default), the same square generated each time, then the live
`BuildingInfo` objects counted by the JVM's own class histogram, which collects
garbage first. Once with the repair off, once on.

  1. Off, the plans outnumber the chunks: the leak is there to repair.
  2. On, fewer plans are alive than off.
  3. On, the same buildings stand: the census of the square is identical.
"""
import atexit
import io
import json
import re
import os
import shutil
import subprocess
import sys
import time

sys.path.insert(0, "testrig")
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
from rcon import Rcon  # noqa: E402
import rig  # noqa: E402
from rig import fail, failures  # noqa: E402

SERVER = rig.SERVER
JAR = rig.jar()
CITY = "lostcities:lostcity"
WORLD = os.path.join(SERVER, "world")
MOD_CONFIG = os.path.join(SERVER, "config", "lostcities_devtool-common.toml")
KEPT_MOD = MOD_CONFIG + ".kept"
SIDE = 24


def write_config(on):
    io.open(MOD_CONFIG, "w", encoding="utf-8", newline="\n").write(
        "[repairs]\n\tfixNeighbourLeak = %s\n" % ("true" if on else "false"))


def plans(pid):
    done = subprocess.run([rig.jdk("jcmd"), str(pid), "GC.class_histogram"],
                          capture_output=True, text=True)
    out = done.stdout
    if "BuildingInfo" not in out:
        print("   jcmd said: %s" % (out + done.stderr)[:400])
    # "  45:   1234   56789  mcjty.lostcities.worldgen.lost.BuildingInfo (lostcities@1.20-7.5.6)":
    # a class from a mod jar carries its module after the name.
    for line in out.splitlines():
        m = re.match(r"\s*\d+:\s+(\d+)\s+\d+\s+mcjty\.lostcities\.worldgen\.lost\.BuildingInfo(\s|$)", line)
        if m:
            return int(m.group(1))
    print("   no BuildingInfo line in: %s" % out[:300])
    return 0


def run(on):
    if os.path.isdir(WORLD):
        shutil.rmtree(WORLD)
    write_config(on)
    proc, log = rig.boot()
    try:
        with Rcon(port=25575, password="lcwiki") as con:
            n = SIDE * 16 - 1
            # forceload takes at most 256 chunks a command, so the square goes in quarters.
            half = SIDE // 2 * 16
            for x0 in (0, half):
                for z0 in (0, half):
                    said = con.command("execute in %s run forceload add %d %d %d %d"
                                       % (CITY, x0, z0, x0 + half - 1, z0 + half - 1))
                    if "rror" in said or "Too many" in said:
                        fail("forceload refused: %s" % said)
            deadline = time.time() + 300
            while time.time() < deadline:
                loaded = con.command("execute in %s if loaded %d 64 %d" % (CITY, n, n))
                if "passed" in loaded.lower():
                    break
                time.sleep(5)
            else:
                fail("the square never finished loading")
            time.sleep(10)
            # Counted before the census, which plans from the server level, where
            # avoidance always answers "unknown" and nothing it plans is cached.
            count = plans(proc.pid)
            census = con.command("execute in %s positioned %d 80 %d run lcdev json lcdev census %d"
                                 % (CITY, SIDE * 8, SIDE * 8, SIDE // 2))
            return count, json.loads(census).get("data", {})
    finally:
        try:
            with Rcon(port=25575, password="lcwiki") as con:
                con.command("stop")
        except Exception:
            pass
        rig.stopped(proc)


if os.path.exists(KEPT_MOD):
    os.remove(KEPT_MOD)
if os.path.isfile(MOD_CONFIG):
    shutil.copy(MOD_CONFIG, KEPT_MOD)


def restore():
    if os.path.isfile(KEPT_MOD):
        shutil.copy(KEPT_MOD, MOD_CONFIG)
        os.remove(KEPT_MOD)
    if os.path.isdir(WORLD):
        shutil.rmtree(WORLD)


atexit.register(restore)
rig.install(SERVER, JAR)
print("jar: %s" % os.path.basename(JAR))

chunks = SIDE * SIDE
off, census_off = run(False)
print("   off: %d plans alive for %d chunks" % (off, chunks))
on, census_on = run(True)
print("   on:  %d plans alive for %d chunks" % (on, chunks))

if off <= chunks:
    fail("1 with the repair off, %d plans for %d chunks: nothing leaked, so the case cannot tell" % (off, chunks))
if on >= off:
    fail("2 the repair kept as many plans alive: %d on, %d off" % (on, off))
same = {k: census_off.get(k) for k in ("buildingChunks", "pairs", "samePairs")} == \
       {k: census_on.get(k) for k in ("buildingChunks", "pairs", "samePairs")} and \
       sorted(json.dumps(g, sort_keys=True) for g in census_off.get("groups", [])) == \
       sorted(json.dumps(g, sort_keys=True) for g in census_on.get("groups", []))
print("   census identical: %s (%s building chunks)" % (same, census_on.get("buildingChunks")))
if not same:
    fail("3 the repair changed what was planned")

if failures:
    print("\n%d FAILED" % len(failures))
    sys.exit(1)
print("\nall cases pass")
