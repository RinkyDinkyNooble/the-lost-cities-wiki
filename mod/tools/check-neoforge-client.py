"""The client-only features work on a real NeoForge client, on each Lost Cities era.

    python mod/tools/check-neoforge-client.py                 8.0.0, 8.2.2, 8.4.6, 9.4.0, 9.5.6
    python mod/tools/check-neoforge-client.py 9.5.6

**This opens a game window for about a minute per version.** It runs
`gradlew :<target>:runVerifyClient` with one Lost Cities jar in the run's mods folder.
`neoforge/src/verify` opens the screens, posts a right click as the event the game
would post, and logs one `DEVTOOL-VERIFY` line per claim. It needs no account: a dev
client plays offline.

Answered here and nowhere else: `anchorCitiesButton`, `rightClickCyclesProfilesBack`,
`fixCustomizeCrash`, and whether the two client mixins apply. Not answered: whether the
screen looks right.

It also joins a server that has the mod from a client that does not, once per jar, because
the CurseForge page says a client install is optional. The client's log has to show the mod
absent, and the server has to count one player still online after a pause.

    python mod/tools/check-neoforge-client.py --join 8.4.6
"""
import glob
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
NEO = os.path.join(REPO, "neoforge")
MANIFEST = json.load(io.open(os.path.join(REPO, "testrig", "versions.json"), encoding="utf-8"))
ERAS = ["8.0.0", "8.2.2", "8.4.6", "9.4.0", "9.5.6"]
TIMEOUT_SECONDS = 420


def one(version):
    v = MANIFEST["versions"][version]
    target = v["devtool_build"].split("/")[2]
    # One game folder per version, because a config left by a newer Lost Cities can stop
    # an older one starting.
    folder = "run-" + version
    run_dir = os.path.join(NEO, "targets", target, folder)
    shutil.rmtree(run_dir, ignore_errors=True)
    mods = os.path.join(run_dir, "mods")
    os.makedirs(mods, exist_ok=True)
    for old in glob.glob(os.path.join(mods, "*.jar")):
        os.remove(old)
    shutil.copy(os.path.join(REPO, "testrig", "downloads", v["mod_jar"]), mods)
    log = os.path.join(run_dir, "logs", "latest.log")
    gradlew = os.path.join(NEO, "gradlew.bat" if os.name == "nt" else "gradlew")
    proc = subprocess.Popen([gradlew, "-p", NEO, ":%s:runVerifyClient" % target, "-Pverify_dir=" + folder,
                             "--console=plain", "-q"],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                            encoding="utf-8", errors="replace")
    try:
        tail = proc.communicate(timeout=TIMEOUT_SECONDS)[0][-1500:]
    except subprocess.TimeoutExpired:
        # gradlew is a shell script, so killing it alone would leave the game window open.
        subprocess.run(["taskkill", "/T", "/F", "/PID", str(proc.pid)], capture_output=True)
        return ["the client did not finish in %d seconds" % TIMEOUT_SECONDS], []
    if not os.path.isfile(log):
        return ["no game log. Gradle said: " + tail], []
    text = io.open(log, encoding="utf-8", errors="replace").read()
    lines = re.findall(r"DEVTOOL-VERIFY (.*)", text)
    bad = [x for x in lines if x.startswith("FAIL")]
    for marker in ("InvalidInjectionException", "Mixin apply failed", "MixinApplyError",
                   "NoSuchMethodError", "NoSuchFieldError", "NoClassDefFoundError"):
        if marker in text:
            hit = next(ln for ln in text.splitlines() if marker in ln)
            bad.append("in the log: " + hit[:200])
    if not any(x.startswith("done") for x in lines):
        bad.append("the verify mod never finished. Last of the log: " + text[-400:])
    return bad, lines


JOIN = ["8.4.6", "9.5.6"]
JOIN_SECONDS = 240


def join_one():
    """In a process of its own, because rig binds its paths at import. True if it joined."""
    os.chdir(REPO)
    sys.path.insert(0, "testrig")
    from rcon import Rcon
    import rig

    version = rig.CHECKS
    v = MANIFEST["versions"][version]
    target = v["devtool_build"].split("/")[2]
    installed = rig.install(rig.SERVER, rig.jar())
    shutil.rmtree(rig.WORLD, ignore_errors=True)
    shutil.rmtree(os.path.join(rig.SERVER, "config"), ignore_errors=True)
    props = io.open(os.path.join(rig.SERVER, "server.properties"), encoding="utf-8").read()
    found = re.search(r"^server-port=(\d+)", props, re.M)
    port = found.group(1) if found else "25565"

    run_dir = os.path.join(NEO, "targets", target, "run-join")
    shutil.rmtree(run_dir, ignore_errors=True)
    os.makedirs(os.path.join(run_dir, "mods"))
    shutil.copy(os.path.join(REPO, "testrig", "downloads", v["mod_jar"]), os.path.join(run_dir, "mods"))
    # A first launch shows the accessibility screen, which would hold the connection back.
    io.open(os.path.join(run_dir, "options.txt"), "w", encoding="utf-8").write("onboardAccessibility:false\n")

    joined = False
    proc, log = rig.boot()
    gradlew = os.path.join(NEO, "gradlew.bat" if os.name == "nt" else "gradlew")
    client = subprocess.Popen([gradlew, "-p", NEO, ":%s:runJoinClient" % target, "-Pjoin_port=" + port,
                               "--console=plain", "-q"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        deadline = time.time() + JOIN_SECONDS
        with Rcon(password="lcwiki") as con:
            while time.time() < deadline and not joined:
                time.sleep(3)
                joined = "There are 1 of" in con.command("list")
                # Refused, and said why in the server's log. No need to wait out the clock.
                if any("lost connection" in line for line in log):
                    break
            if joined:
                time.sleep(5)
                joined = "There are 1 of" in con.command("list")
    finally:
        # gradlew is a shell script, so the whole tree has to go or the window stays open.
        subprocess.run(["taskkill", "/T", "/F", "/PID", str(client.pid)], capture_output=True)
        client.wait(60)
        with Rcon(password="lcwiki") as con:
            con.command("stop")
        rig.stopped(proc)
        if os.path.isfile(installed):
            os.remove(installed)
    client_log = os.path.join(run_dir, "logs", "latest.log")
    text = io.open(client_log, encoding="utf-8", errors="replace").read() if os.path.isfile(client_log) else ""
    if "The Lost Cities - DevTool loaded" in text:
        print("FAIL the client has the mod, so this proves nothing about a client without it")
        return 2
    said = [line.strip()[:150] for line in log if "lost connection" in line]
    print("%s, a client without the mod: %s" % (version, "joined and stayed" if joined
                                                else "did not join. " + (said[0] if said else "")))
    return 0 if joined else 1


def join(version):
    run = subprocess.run([sys.executable, os.path.abspath(__file__), "--join-one"],
                         env=dict(os.environ, LCRIG_CHECKS=version), capture_output=True, text=True,
                         encoding="utf-8", errors="replace")
    shown = [x for x in run.stdout.strip().splitlines() if not x.startswith("rig: ")]
    print("  " + (shown[-1][:220] if shown else run.stderr[-300:]), flush=True)
    return ["%s: a client without the mod, exit %d" % (version, run.returncode)] if run.returncode else []


def main():
    if "--join-one" in sys.argv:
        return join_one()
    if "--join" in sys.argv:
        problems = []
        for version in [a for a in sys.argv[1:] if not a.startswith("-")] or JOIN:
            problems += join(version)
        print()
        print("\n".join("FAIL " + p for p in problems) or "a client without the mod joins")
        return 1 if problems else 0
    wanted = sys.argv[1:] or ERAS
    failed = []
    for version in wanted:
        bad, lines = one(version)
        print(version, flush=True)
        for line in lines:
            print("  " + line[:150])
        for line in bad:
            if line not in lines:
                print("  FAIL " + line[:240])
        if bad:
            failed.append(version)
    print()
    if failed:
        print("FAILED on: " + ", ".join(failed))
        return 1
    print("client features hold on: " + ", ".join(wanted))
    if sys.argv[1:]:
        return 0
    problems = []
    for version in JOIN:
        problems += join(version)
    print("\n".join("FAIL " + p for p in problems) or "a client without the mod joins")
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
