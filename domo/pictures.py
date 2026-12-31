# SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
# SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
"""Takes the pictures for app stores on an emulator, with made-up content.

    python3 domo/pictures.py <app.apk> <folder>

.github/workflows/pictures.yml runs it. The chosen ones belong in
fastlane/metadata/android/en-US/images/phoneScreenshots.
"""
import json
import subprocess
import sys
import tempfile
import time

import check
from check import APP, CODE, Computer, adb, become, restart_app, shell, until

PERMISSIONS = ["READ_PHONE_STATE", "CALL_PHONE", "ANSWER_PHONE_CALLS", "READ_CALL_LOG", "READ_CONTACTS", "POST_NOTIFICATIONS",
               "READ_SMS", "SEND_SMS", "RECEIVE_SMS", "CAMERA", "RECORD_AUDIO", "BLUETOOTH_CONNECT", "BLUETOOTH_SCAN",
               "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"]
KINDS = ["battery", "clipboard", "mpris", "mpris.request", "runcommand", "runcommand.request", "mousepad.request",
         "presenter", "share.request", "findmyphone.request", "ping", "systemvolume", "systemvolume.request", "notification",
         "notification.request", "telephony", "callcontrol", "callcontrol.request", "lock", "lock.request", "sms.messages", "sms.request",
         "sms.request_conversations", "sms.request_conversation", "sftp", "sftp.request", "contacts.request_all_uids_timestamps", "domo.apps",
         "domo.apps.request", "domo.control", "domo.control.request", "domo.tiles", "domo.tiles.request", "domo.photos", "domo.photos.request",
         "domo.hotspot", "domo.hotspot.request"]
COMMANDS = {"Lock the Mac": "pmset displaysleepnow", "Say hello": "domo:notify Hello", "Mute": "domo:mute",
            "Start a backup": "tmutil startbackup", "Open Notes": "open -a Notes"}


def settle():
    """Waits until Android itself runs, which starts anew when something of it fails, and tells which process it is."""
    adb("wait-for-device")
    until(lambda: "found" in shell("service check activity").replace("not found", ""), "Android runs", 90)
    return shell("pidof system_server")


def show(page, computer):
    extra = f"--es deviceId {computer.id}" if computer else ""
    print(shell(f"am start -W --activity-clear-task -n {APP}/{CODE}.{page} {extra}"), flush=True)
    time.sleep(4)


def take(name, folder):
    for night in ("no", "yes"):
        shell(f"cmd uimode night {night}")
        time.sleep(4)
        picture = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, check=True).stdout
        with open(f"{folder}/{name}-{'dark' if night == 'yes' else 'light'}.png", "wb") as file:
            file.write(picture)
    shell("cmd uimode night no")
    time.sleep(2)


def tell(computer):
    computer.send("kdeconnect.battery", currentCharge=82, isCharging=True, thresholdEvent=0)
    computer.send("kdeconnect.runcommand", canAddCommand=True, commandList=json.dumps(
        {str(number): {"name": name, "command": command} for number, (name, command) in enumerate(COMMANDS.items())}))
    computer.send("kdeconnect.systemvolume", sinkList=[{"name": "speakers", "description": "MacBook Air Speakers", "volume": 60,
                                                         "maxVolume": 100, "muted": False, "enabled": True}])
    computer.send("kdeconnect.mpris", playerList=["Music"], supportAlbumArtPayload=False)
    computer.send("kdeconnect.mpris", player="Music", title="Evening Walk", artist="The Otters", album="Riverside",
                  isPlaying=True, canPlay=True, canPause=True, canGoNext=True, canGoPrevious=True, canSeek=True,
                  volume=60, length=243000, pos=97000, loopStatus="None", shuffle=False)
    time.sleep(3)


def main(app, folder):
    adb("install", "-r", app)
    with tempfile.TemporaryDirectory() as keys:
        become("root")
        shell("svc power stayon true; wm dismiss-keyguard; settings put global window_animation_scale 0; "
              "settings put global sysui_demo_allowed 1; settings put global device_name Pixel")
        show("ui.MainActivity", None)
        until(lambda: "preferences" in shell(f"ls /data/data/{APP}/shared_prefs"), "the app's settings", 40)
        time.sleep(3)
        take("start", folder)
        shell(f"am force-stop {APP}")
        computer = Computer(keys)
        computer.title = "MacBook Air"
        computer.pair(keys)

        show("ui.setup.SetupActivity", None)
        take("setup", folder)
        allow = [f"pm grant {APP} android.permission.{permission}" for permission in PERMISSIONS]
        allow += [f"cmd appops set {APP} {name} allow" for name in ("MANAGE_EXTERNAL_STORAGE", "SYSTEM_ALERT_WINDOW", "RECEIVE_SENSITIVE_NOTIFICATIONS")]
        allow += [f"cmd deviceidle whitelist +{APP}", f"cmd notification allow_listener {APP}/{CODE}.plugins.notifications.NotificationReceiver"]
        for command in allow:
            said = shell(command)
            print(f"{command.replace(APP, 'APP')}: {said or 'done'}; system {settle()}", flush=True)
        restart_app()
        adb("forward", f"tcp:{check.PORT}", "tcp:1716")
        both = [f"kdeconnect.{kind}" for kind in KINDS]
        # What the phone would still want to be allowed for isn't asked of it.
        computer.connect(both, [kind for kind in both if "mousepad" not in kind and "contacts" not in kind])
        for command in ("enter", "clock -e hhmm 0941", "battery -e level 100 -e plugged false", "notifications -e visible false",
                        "network -e wifi show -e level 4 -e fully true", "network -e mobile hide"):
            shell(f"am broadcast -a com.android.systemui.demo -e command {command}")
        tell(computer)
        for name, page in {"device": "ui.MainActivity", "media": "plugins.mpris.MprisActivity", "commands": "plugins.runcommand.RunCommandActivity",
                           "touchpad": "plugins.mousepad.MousePadActivity", "presenter": "plugins.presenter.PresenterActivity"}.items():
            show(page, computer)
            tell(computer)
            take(name, folder)
        computer.disconnect()


if __name__ == "__main__":
    main(*sys.argv[1:3])
