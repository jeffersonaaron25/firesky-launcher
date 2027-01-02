#!/usr/bin/env python3
"""Runs setup.sh, or setup.ps1 on Windows, against a pretend TV, and checks what it leaves switched on.

    python3 tools/test-setup.py            setup.sh
    python3 tools/test-setup.py pwsh       setup.ps1, in that PowerShell

This file is the pretend adb as well: the scripts find it on the PATH and call it back with --adb.
"""
import json
import os
import pathlib
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
PKG = "com.firesky.launcher"
LIST = "enabled_accessibility_services"


def adb(args):
    """As much of a Fire TV as the scripts talk to. What it's told is kept in a file."""
    file = pathlib.Path(os.environ["PRETEND_TV"])
    tv = json.loads(file.read_text())
    if args[:1] == ["-s"]:
        args = args[2:]
    code = 0
    if args[0] == "connect":
        print("connected to " + args[1])
    elif args[0] == "get-state":
        print("device")
    elif args[0] == "uninstall":
        tv["foreign"] = False
        tv["log"].append("uninstall")
        print("Success")
    elif args[0] == "install":
        if tv["foreign"]:
            print("adb: failed to install: Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]", file=sys.stderr)
            code = 1
        else:
            tv["log"].append("install")
            print("Performing Streamed Install\nSuccess")
    elif args[0] == "shell":
        words = " ".join(args[1:]).replace("'", "").split()
        line = " ".join(words)
        tv["log"].append(line)
        if words[:3] == ["settings", "get", "secure"]:
            print(tv[LIST])
        elif words[:3] == ["settings", "put", "secure"] and words[3] == LIST:
            tv[LIST] = words[4]
        elif words[:2] == ["am", "force-stop"]:
            # Android takes a stopped app's service off the list, and can do it again a little later.
            tv["drops"] = tv["late"]
            tv[LIST] = ":".join(x for x in tv[LIST].split(":") if not x.startswith(PKG + "/")) or "null"
        elif words[:2] == ["dumpsys", "window"]:
            print("  mCurrentFocus=Window{1 u0 com.amazon.tv.launcher/com.amazon.tv.launcher.ui.HomeActivity_vNext}")
        elif any(w in tv["refuses"] for w in words):
            print("java.lang.SecurityException: not allowed on this TV", file=sys.stderr)
            code = 255
        if words[:3] == ["settings", "get", "secure"] and tv["drops"] > 0:
            tv["drops"] -= 1
            tv[LIST] = ":".join(x for x in tv[LIST].split(":") if not x.startswith(PKG + "/")) or "null"
    file.write_text(json.dumps(tv))
    return code


def run(shell, refuses=(), services="null", foreign=False, late=0, extra=()):
    with tempfile.TemporaryDirectory() as d:
        d = pathlib.Path(d)
        tv = d / "tv.json"
        tv.write_text(json.dumps({LIST: services, "refuses": list(refuses), "foreign": foreign, "late": late, "drops": 0, "log": []}))
        apk = d / "FireSky.apk"
        apk.write_bytes(b"apk")
        bin_ = d / "bin"
        bin_.mkdir()
        if os.name == "nt":
            (bin_ / "adb.cmd").write_text('@"%s" "%s" --adb %%*\r\n' % (sys.executable, __file__))
        else:
            (bin_ / "adb").write_text('#!/bin/sh\nexec "%s" "%s" --adb "$@"\n' % (sys.executable, pathlib.Path(__file__).resolve()))
            (bin_ / "adb").chmod(0o755)
        env = dict(os.environ, PATH=str(bin_) + os.pathsep + os.environ["PATH"], PRETEND_TV=str(tv), FIRESKY_DIR=str(d / "home"), FIRESKY_WAIT="0.05", FIRESKY_TEST="1")
        if shell == "bash":
            cmd = ["bash", str(ROOT / "setup.sh"), "10.0.0.5", "--apk", str(apk)] + (["--replace"] if "replace" in extra else [])
        else:
            cmd = [shell, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(ROOT / "setup.ps1"), "10.0.0.5", "-Apk", str(apk)] + (["-Replace"] if "replace" in extra else [])
        p = subprocess.run(cmd, env=env, capture_output=True, text=True, timeout=180)
        return p.returncode, p.stdout + p.stderr, json.loads(tv.read_text())


def check(name, ok, *why):
    print(("ok    " if ok else "FAIL  ") + name)
    if not ok:
        print(*why, sep="\n")
        sys.exit(1)


def main(shell):
    own = PKG + "/.HomeKey"
    grants = ["READ_LOGS", "WRITE_SECURE_SETTINGS", "READ_EXTERNAL_STORAGE", "GET_USAGE_STATS", "REQUEST_INSTALL_PACKAGES", "allow_listener"]

    code, out, tv = run(shell)
    check("a new TV has everything", code == 0 and tv[LIST] == own and all(any(g in l for l in tv["log"]) for g in grants) and "Done." in out and "without" not in out, out, tv)
    check("and FireSky opens over Amazon's home", any("am start -n " + PKG in l for l in tv["log"]), tv)

    code, out, tv = run(shell, refuses=["android.permission.READ_LOGS"])
    check("a TV that refuses the log still gets the Home button", code == 0 and tv[LIST] == own and "Netflix's Continue list" in out and "Done." in out, out, tv)
    check("and everything after it", any("allow_listener" in l for l in tv["log"]) and any("WRITE_SECURE" in l for l in tv["log"]), tv)

    other = "com.example/.Reader"
    code, out, tv = run(shell, services="%s/%s.HomeKey:%s" % (PKG, PKG, other))
    check("another app's service stays, and ours is there once", code == 0 and tv[LIST] == other + ":" + own, out, tv)

    code, out, tv = run(shell, late=2)
    check("a service Android drops late is put back", code == 0 and tv[LIST] == own and "Done." in out, out, tv)

    code, out, tv = run(shell, foreign=True, extra=["replace"])
    check("one signed with another key is replaced when asked", code == 0 and tv["log"].count("uninstall") == 1 and "install" in tv["log"], out, tv)

    code, out, tv = run(shell, late=999)
    check("and it says so when Home won't stay on", code != 0 and "didn't stay on" in out, out, tv)


if __name__ == "__main__":
    if sys.argv[1:2] == ["--adb"]:
        sys.exit(adb(sys.argv[2:]))
    main(sys.argv[1] if len(sys.argv) > 1 else "bash")
