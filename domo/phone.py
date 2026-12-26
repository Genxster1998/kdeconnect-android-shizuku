# SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
# SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
"""Tries control through Shizuku on somebody's real phone, without root.

    ANDROID_SERIAL=... python3 domo/phone.py <debug.apk> <scrcpy-server>

Needs a debug build, which has an id of its own and lets adb write down a
pairing. With DOMO_THEN, runs that command in place of its own checks: Domo's
scripts/check-phone.sh, which then goes through Shizuku. It makes no calls, doesn't lock the phone, says nothing about what's
on it, and removes the app afterwards.
"""
import hashlib
import os
import re
import subprocess
import sys
import tempfile
import time

import check
from check import CODE, SHIZUKU_PERMISSION, Computer, Control, adb, ok, processes, shell, until

check.APP = APP = "com.genx.domo.debug"
KNOWN = ["kdeconnect.domo.apps", "kdeconnect.domo.control"], ["kdeconnect.domo.apps.request", "kdeconnect.domo.control.request"]


def pair(computer, folder):
    place, original = f"/data/data/{APP}/shared_prefs", check.shell

    def as_app(command):
        # Only the app itself may write there.
        for copied in re.findall(r"cp (/data/local/tmp/settings\.xml) (\S+)", command):
            original(f"chmod 644 {copied[0]}; cat {copied[0]} | run-as {APP} sh -c 'cat > {copied[1]}'")
        return ""

    check.shell = as_app
    try:
        computer.pair(folder)
    finally:
        check.shell = original
    allowed = '<map><boolean name="control_allowed" value="true" /></map>'
    shell(f"echo '{allowed}' | run-as {APP} sh -c 'cat > {place}/{computer.id}_ControlPlugin_preferences.xml'; rm -f /data/local/tmp/settings.xml")


def start(computer):
    shell(f"am force-stop {APP}; logcat -c")
    shell(f"am start -W --activity-clear-task -n {APP}/{CODE}.ui.MainActivity")
    # KDE Connect may be on this phone as well, and have the usual port.
    said = until(lambda: re.findall(r"Using port (\d+)", shell(f"logcat -d --pid=$(pidof {APP}) -s KDE/LanLink")), "it listens")
    adb("forward", f"tcp:{check.PORT}", f"tcp:{said[0]}")
    return computer.connect(*KNOWN)


def hand_over(computer, state, folder):
    """Domo on the Mac takes the place of this computer, while this keeps the connection."""
    if "port" not in state:
        state = check.control_state(computer, lambda b: "port" in b, 30)
    Control(computer, state["port"])
    with check.secure(computer, check.CONTROL_PORT) as stream:
        fingerprint = hashlib.sha256(stream.getpeercert(True)).hexdigest()
    host = os.environ["ANDROID_SERIAL"].split(":")[0]
    subprocess.run(os.environ["DOMO_THEN"], shell=True, check=True, env=os.environ | {
        "DOMO_CHECK_IDENTITY": folder, "DOMO_CHECK_ID": computer.id,
        "DOMO_CHECK_SHIZUKU": f"{host},{state['port']},{':'.join(re.findall('..', fingerprint))}",
    })


def main(app, scrcpy):
    version = int(shell("getprop ro.build.version.sdk"))
    print(f"Android {shell('getprop ro.build.version.release')}, {shell('getprop ro.product.model')}", flush=True)
    said = adb("install", "-r", app, check=False)
    assert "Success" in said, said
    before = processes("shizuku_server") | processes("shizuku_plus_server")
    try:
        with tempfile.TemporaryDirectory() as folder:
            shell(f"am start -W -n {APP}/{CODE}.ui.MainActivity")
            until(lambda: "preferences" in shell(f"run-as {APP} ls shared_prefs"), "the app's settings", 40)
            time.sleep(2)
            shell(f"am force-stop {APP}")
            computer = Computer(folder)
            pair(computer, folder)
            for permission in ("android.permission.POST_NOTIFICATIONS", SHIZUKU_PERMISSION):
                print(f"  {permission.rsplit('.', 1)[1]}: {shell(f'pm grant {APP} {permission}').splitlines()[:2] or 'granted'}")
            if not before:
                check.start_shizuku()
            phone = start(computer)
            assert set(KNOWN[1]) <= set(phone["incomingCapabilities"]), "it doesn't know them"
            ok("Connected")
            state = check.control_state(computer, lambda b: True)
            print(f"  { {key: state[key] for key in ('isAllowed', 'shizuku')} }")
            if "DOMO_THEN" in os.environ:
                hand_over(computer, state, folder)
            else:
                check.check_control(computer, version, scrcpy, folder)
                check.check_setup(version)
            computer.disconnect()
    finally:
        # As it was found.
        started = (processes("shizuku_server") | processes("shizuku_plus_server")) - before
        if started and not before:
            shell(f"kill {' '.join(started)}")
        for port in (check.PORT, check.SIDE_PORT, check.CONTROL_PORT):
            adb("forward", "--remove", f"tcp:{port}", check=False)
        shell("rm -rf /data/local/tmp/check /data/local/tmp/ui.xml /data/local/tmp/settings.xml")
        if "keep" not in os.environ.get("DOMO", ""):
            adb("uninstall", APP, check=False)
    print("Everything works.")


if __name__ == "__main__":
    main(*sys.argv[1:3])
