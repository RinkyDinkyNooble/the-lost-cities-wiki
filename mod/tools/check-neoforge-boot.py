"""The built NeoForge jars boot on every Lost Cities 8.x and 9.x, and patch what they should.

    python mod/tools/check-neoforge-boot.py                  every version, about 30 minutes
    python mod/tools/check-neoforge-boot.py 8.2.2 9.5.6      these versions

`check-neoforge-sweep.py` reads the jars and says what each version should get. This
boots each one and says what it got: the server starts over a fresh world with the
built jar, a city generates, a command answers, and the class Mixin wrote out for each
target holds the handler that belongs there, and only that.

A skipped repair is checked in both directions. Finding its handler on a version
`MixinPlugin` should skip would mean the plugin stopped looking, and missing it on a
version with the bug would mean the repair quietly does nothing.

`LCRIG_SERVER` boots on another install of the same Minecraft line, which is how the
bundled jar is run on 1.21 and on 1.21.1.

Client mixins cannot be checked here: a dedicated server never loads their targets.
"""
import importlib.util
import io
import json
import os
import re
import shutil
import subprocess
import sys
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))

BAD = ("InvalidInjectionException", "Mixin apply failed", "Critical injection failure",
       "MixinApplyError", "Error generating")
# A linkage error is ours only if it names this mod or Lost Cities. Others are said at every
# boot with no fault behind them: a decompiler -Dmixin.debug.export asks for and the server
# lacks, and on 21.11 a Netty class for another operating system, at shutdown.
LINK_ERRORS = ("NoSuchMethodError", "NoSuchFieldError", "NoClassDefFoundError")
OURS = ("lostcitiesdevtool", "mcjty")
# Lost Cities' own fault on these. `Index -1 out of bounds for length 16` at generation, in 4
# of 4 worlds on 8.3.2 with no DevTool installed, and gone in 8.3.3. Printed as `null` once
# the JVM has thrown it often enough to stop filling in the message.
LOST_CITIES_FAULTS = {"8.3.0", "8.3.1", "8.3.2"}

ALWAYS = [("BuildingInfo", "mcjty/lostcities/worldgen/lost/BuildingInfo", "lostcitiesdevtool$nameTheBuilding"),
          ("fault report", "mcjty/lostcities/worldgen/LostCityFeature", "lostcitiesdevtool$report"),
          ("sphere guard", "mcjty/lostcities/worldgen/LostCitySphereFeature", "lostcitiesdevtool$guardSphereGeneration"),
          ("profiles", "mcjty/lostcities/config/ProfileSetup", "lostcitiesdevtool$"),
          ("json5", "net/minecraft/resources/FileToIdConverter", "lostcitiesdevtool$")]


def one():
    """One version, in a process of its own, because rig binds its paths at import."""
    os.chdir(REPO)
    sys.path.insert(0, "testrig")
    from rcon import Rcon
    import rig

    spec = importlib.util.spec_from_file_location("sweep", os.path.join(HERE, "check-neoforge-sweep.py"))
    sweep = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(sweep)

    version = rig.CHECKS
    shape = sweep.shape_of(os.path.join("testrig", "downloads", rig._TARGET["mod_jar"]), version)
    if sweep.failures:
        for line in sweep.failures:
            print("FAIL " + line)
        return 1

    problems = []
    installed = rig.install(rig.SERVER, rig.jar())
    export = os.path.join(rig.SERVER, ".mixin.out")
    shutil.rmtree(export, ignore_errors=True)
    shutil.rmtree(rig.WORLD, ignore_errors=True)
    shutil.rmtree(os.path.join(rig.SERVER, "config"), ignore_errors=True)
    cfg = os.path.join(rig.SERVER, "config", "lostcities")
    os.makedirs(os.path.join(cfg, "profiles"))
    io.open(os.path.join(cfg, "profiles", "devtoolcheck.json"), "w", encoding="utf-8", newline="\n").write(
        json.dumps({"cityChance": 1.0}, indent=2) + "\n")
    io.open(os.path.join(cfg, "common.toml"), "w", encoding="utf-8", newline="\n").write(
        '[profiles]\n    dimensionsWithProfiles = ["lostcities:lostcity=devtoolcheck"]\n')

    answer = ""
    try:
        proc, log = rig.boot(must_start=False, jvm_args=("-Dmixin.debug.export=true",))
        if proc is None:
            print("\n".join(x[:240] for x in log[-20:]))
            problems.append("the server did not start")
        else:
            with Rcon(port=25575, password="lcwiki") as con:
                con.command("execute in lostcities:lostcity run forceload add 0 0 63 63")
                deadline = time.time() + 45
                while time.time() < deadline:
                    time.sleep(3)
                    export_class = os.path.join(export, "class", "mcjty", "lostcities", "worldgen",
                                                "LostCityTerrainFeature.class")
                    if os.path.isfile(export_class):
                        break
                time.sleep(4)
                answer = con.command("lcdev report")
                con.command("execute in lostcities:lostcity run forceload remove all")
                con.command("stop")
            rig.stopped(proc)
    finally:
        if os.path.isfile(installed):
            os.remove(installed)

    if proc is None:
        for line in problems:
            print("FAIL " + line)
        return 1

    text = "\n".join(log)
    for bad in BAD:
        if bad == "Error generating" and version in LOST_CITIES_FAULTS:
            continue
        for line in log:
            if bad in line:
                problems.append("in the log: " + line.strip()[:220])
                break
    for bad in LINK_ERRORS:
        for line in log:
            if bad in line and any(o in line for o in OURS):
                problems.append("in the log: " + line.strip()[:220])
                break
    if "Unknown or incomplete command" in answer or not answer.strip():
        problems.append("lcdev report answered: %r" % answer[:120])

    def holds(target, handler):
        path = os.path.join(export, "class", *target.split("/")) + ".class"
        return os.path.isfile(path) and handler.encode() in open(path, "rb").read()

    for label, target, handler in ALWAYS:
        if not holds(target, handler):
            problems.append("%s: %s has no %s" % (label, target, handler))
    wanted = shape["fixFullStreetShape"] == "repairs"
    for target in ("mcjty/lostcities/worldgen/lost/BuildingInfo", "mcjty/lostcities/worldgen/LostCityTerrainFeature"):
        if holds(target, "lostcitiesdevtool$reachFullStreet") != wanted:
            problems.append("fixFullStreetShape: %s should%s hold the repair" % (target, "" if wanted else " not"))
    wanted = shape["fixBelowPart"] == "repairs"
    if holds("mcjty/lostcities/worldgen/lost/cityassets/ConditionContext", "lostcitiesdevtool$readBelowPart") != wanted:
        problems.append("fixBelowPart: ConditionContext should%s hold the repair" % ("" if wanted else " not"))

    skipped = len(re.findall(r"skipped: this Lost Cities has no", text))
    expected = (0 if shape["fixBelowPart"] == "repairs" else 2) + (0 if shape["fixFullStreetShape"] == "repairs" else 2)
    if skipped != expected:
        problems.append("the log says %d mixins were skipped, %d expected" % (skipped, expected))

    for line in problems:
        print("FAIL " + line)
    print("%s on %s: %d skipped, report answered %d characters" % (version, rig.SERVER.split("/")[-1], skipped, len(answer)))
    return 1 if problems else 0


def main():
    if os.environ.get("LCRIG_CHECKS") and "--one" in sys.argv:
        return one()
    manifest = json.load(io.open(os.path.join(REPO, "testrig", "versions.json"), encoding="utf-8"))
    every = sorted((k for k, v in manifest["versions"].items() if "devtool_build" in v),
                   key=lambda s: [int(x) for x in s.split(".")])
    wanted = [a for a in sys.argv[1:] if not a.startswith("-")] or every
    bad = []
    for version in wanted:
        started = time.time()
        run = subprocess.run([sys.executable, os.path.abspath(__file__), "--one"],
                             env=dict(os.environ, LCRIG_CHECKS=version), capture_output=True,
                             text=True, encoding="utf-8", errors="replace")
        lines = (run.stdout + run.stderr).strip().splitlines()
        shown = [x for x in lines if not x.startswith("rig: ")]
        print("%-7s exit %d %4.0fs  %s" % (version, run.returncode, time.time() - started, shown[-1][:140] if shown else ""), flush=True)
        if run.returncode:
            bad.append(version)
            for line in shown[:-1][:20]:
                print("    " + line[:230], flush=True)
    print()
    if bad:
        print("FAILED on %d of %d: %s" % (len(bad), len(wanted), ", ".join(bad)))
        return 1
    print("%d Lost Cities versions boot with the built jar and hold the right patches" % len(wanted))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
