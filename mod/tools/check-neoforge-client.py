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
"""
import glob
import io
import json
import os
import re
import shutil
import subprocess
import sys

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


def main():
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
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
