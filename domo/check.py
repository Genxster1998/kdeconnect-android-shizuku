# SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
# SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
"""Tries Domo for Android on an emulator.

    python3 domo/check.py <app.apk> <shizuku.apk> <scrcpy-server>

It connects to the app like a computer does, lets somebody call the emulator,
and asks for what Domo for macOS asks for: the apps, calls, locking, the
clipboard's monitor, and what adb offers, by way of Shizuku.
adb has to be allowed to become root there, which emulators without Google's
Play Store do.
"""
import base64
import json
import os
import re
import socket
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
import time
import uuid

APP = "com.genx.domo"
CODE = "org.kde.kdeconnect"
SHIZUKU = "moe.shizuku.privileged.api"
SHIZUKU_PERMISSION = "moe.shizuku.manager.permission.API_V23"
MONITOR = f"{APP}:clipboard_monitor"
PORT = 17164
SIDE_PORT = 17165
CONTROL_PORT = 17166
PAUSED = "Clipboard sync is paused"


def adb(*command, check=True):
    done = subprocess.run(["adb", *command], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace", timeout=180)
    assert not check or done.returncode == 0, f"adb {' '.join(command)}: {done.stdout}"
    return done.stdout.strip()


def shell(command):
    return adb("shell", command, check=False)


def until(test, what, within=20.0):
    end = time.time() + within
    while True:
        value = test()
        if value:
            return value
        if time.time() > end:
            raise TimeoutError(f"not within {within:.0f} s: {what}")
        time.sleep(0.4)


def become(user):
    """Restarts adb on the phone, which ends everything that was started with it."""
    adb("root" if user == "root" else "unroot", check=False)
    time.sleep(1.5)
    adb("wait-for-device")
    until(lambda: shell("id -un") == user, f"adb as {user}", 40)
    adb("forward", f"tcp:{PORT}", "tcp:1716")


def ok(what):
    print(f"✓ {what}", flush=True)


class Computer:
    title = "Check"
    INCOMING = ["kdeconnect.callcontrol", "kdeconnect.lock", "kdeconnect.telephony", "kdeconnect.clipboard",
                "kdeconnect.clipboard.connect", "kdeconnect.domo.apps", "kdeconnect.domo.control",
                "kdeconnect.domo.tiles"]
    OUTGOING = ["kdeconnect.callcontrol.request", "kdeconnect.lock.request", "kdeconnect.clipboard",
                "kdeconnect.domo.apps.request", "kdeconnect.domo.control.request", "kdeconnect.domo.tiles.request",
                "kdeconnect.mousepad.request"]

    def __init__(self, folder, name="computer"):
        self.id = uuid.uuid4().hex
        self.key, self.certificate = os.path.join(folder, f"{name}-key.pem"), os.path.join(folder, f"{name}.pem")
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "3650", "-keyout", self.key,
                        "-out", self.certificate, "-subj", f"/O=KDE/OU=KDE Connect/CN={self.id}"], check=True, capture_output=True)
        self.socket = None
        self.packets = []
        self.arrived = threading.Condition()

    def pair(self, folder):
        """Writes down on the phone what the app does when somebody accepts the pairing."""
        with open(self.certificate) as file:
            certificate = base64.b64encode(ssl.PEM_cert_to_DER_cert(file.read())).decode()
        head = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n"
        files = {
            "trusted_devices": f'{head}<boolean name="{self.id}" value="true" />\n</map>\n',
            self.id: f'{head}<string name="certificate">{certificate}</string>\n<string name="deviceName">{self.title}</string>\n'
                     f'<string name="deviceType">laptop</string>\n<int name="protocolVersion" value="8" />\n</map>\n',
        }
        place = f"/data/data/{APP}/shared_prefs"
        for name, text in files.items():
            path = os.path.join(folder, "settings.xml")
            with open(path, "w") as file:
                file.write(text)
            adb("push", path, "/data/local/tmp/settings.xml")
            shell(f"cp /data/local/tmp/settings.xml {place}/{name}.xml")
        shell(f"rm /data/local/tmp/settings.xml; chown $(stat -c %u:%g /data/data/{APP}) {place}/*.xml; "
              f"chmod 660 {place}/*.xml; restorecon -R /data/data/{APP}")

    def line(self, kind, body):
        return (json.dumps({"id": int(time.time() * 1000), "type": kind, "body": body}) + "\n").encode()

    def connect(self, incoming=INCOMING, outgoing=OUTGOING, within=90):
        self.disconnect()
        identity = {"deviceId": self.id, "deviceName": self.title, "deviceType": "laptop", "protocolVersion": 8,
                    "incomingCapabilities": incoming, "outgoingCapabilities": outgoing, "tcpPort": 1716}
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(self.certificate, self.key)
        end = time.time() + within
        while True:
            try:
                plain = socket.create_connection(("127.0.0.1", PORT), 10)
                plain.sendall(self.line("kdeconnect.identity", identity))
                # In KDE Connect, whoever connects is the server for TLS.
                self.socket = context.wrap_socket(plain, server_side=True)
                self.socket.sendall(self.line("kdeconnect.identity", identity))
                stream = self.socket.makefile("rb")
                phone = json.loads(stream.readline())
                assert phone["type"] == "kdeconnect.identity", phone
                break
            except (OSError, ValueError) as problem:
                assert time.time() < end, f"can't connect: {problem}"
                # The app takes one connection a second.
                time.sleep(1.6)
        self.socket.settimeout(None)
        self.packets = []
        threading.Thread(target=self.listen, args=(stream, self.packets), daemon=True).start()
        return phone["body"]

    def listen(self, stream, packets):
        try:
            for line in stream:
                with self.arrived:
                    packets.append(json.loads(line))
                    self.arrived.notify_all()
        except (OSError, ValueError):
            pass

    def disconnect(self):
        if self.socket:
            try:
                self.socket.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            self.socket.close()
            self.socket = None

    def send(self, kind, **body):
        self.socket.sendall(self.line(kind, body))

    def expect(self, kind, test=lambda body: True, within=20.0, what=""):
        """The first packet like this, those that came before included."""
        end = time.time() + within
        with self.arrived:
            while True:
                for packet in self.packets:
                    if packet["type"] == kind and test(packet["body"]):
                        self.packets.remove(packet)
                        self.payload = packet.get("payloadTransferInfo"), packet.get("payloadSize", 0)
                        return packet["body"]
                left = end - time.time()
                assert left > 0, f"no {kind} {what}, only {[(p['type'], p['body']) for p in self.packets]}"
                self.arrived.wait(left)

    def forget(self):
        with self.arrived:
            self.packets.clear()

    def call(self, action, number=None):
        request = uuid.uuid4().hex
        body = {"requestId": request, "action": action}
        if number is not None:
            body["phoneNumber"] = number
        self.send("kdeconnect.callcontrol.request", **body)
        return self.expect("kdeconnect.callcontrol", lambda b: b.get("requestId") == request, what=f"for {action}")["result"]

    def lock_state(self):
        with self.arrived:
            self.packets[:] = [p for p in self.packets if p["type"] != "kdeconnect.lock"]
        self.send("kdeconnect.lock.request", requestLocked=True)
        return self.expect("kdeconnect.lock", lambda b: "isLocked" in b)


def secure(identity, port):
    """A connection of its own to the phone's app, as the paired computer."""
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.check_hostname, context.verify_mode = False, ssl.CERT_NONE
    context.load_cert_chain(identity.certificate, identity.key)
    plain = socket.create_connection(("127.0.0.1", port), 10)
    plain.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    return context.wrap_socket(plain)


class Control:
    """Asks the phone's app like one asks adb."""

    def __init__(self, computer, port):
        self.computer = computer
        adb("forward", f"tcp:{CONTROL_PORT}", f"tcp:{port}")

    def open(self, service, identity=None):
        stream = secure(identity or self.computer, CONTROL_PORT)
        stream.settimeout(30)
        stream.sendall(b"%04x" % len(service.encode()) + service.encode())
        status = self.read(stream, 4)
        if status == b"FAIL":
            raise PermissionError(self.read(stream, int(self.read(stream, 4), 16)).decode())
        assert status == b"OKAY", status
        return stream

    @staticmethod
    def read(stream, count):
        data = bytearray()
        while len(data) < count:
            part = stream.recv(min(count - len(data), 1 << 16))
            if not part:
                raise EOFError(f"after {len(data)} of {count} bytes")
            data += part
        return bytes(data)

    def packet(self, stream):
        kind, length = struct.unpack("<BI", self.read(stream, 5))
        return kind, self.read(stream, length)

    def shell(self, command):
        said = {1: b"", 2: b""}
        with self.open(f"shell,v2,raw:{command}") as stream:
            while True:
                kind, data = self.packet(stream)
                if kind == 3:
                    return said[1].decode().strip(), said[2].decode().strip(), data[0]
                said[kind] += data

    def push(self, path, data):
        with self.open("sync:") as stream:
            target = f"{path},{0o644}".encode()
            stream.sendall(b"SEND" + struct.pack("<I", len(target)) + target)
            for start in range(0, len(data), 1 << 16):
                chunk = data[start:start + (1 << 16)]
                stream.sendall(b"DATA" + struct.pack("<I", len(chunk)) + chunk)
            stream.sendall(b"DONE" + struct.pack("<I", int(time.time())))
            status, length = struct.unpack("<4sI", self.read(stream, 8))
            assert status == b"OKAY", self.read(stream, length)


# The phone

def is_running():
    return bool(re.search(rf"{re.escape(APP)}\s*$", shell("ps -A 2>/dev/null; ps"), re.M))


def restart_app():
    shell(f"am force-stop {APP}")
    # Android may give a start to the old window, which nothing stands behind.
    for _ in range(5):
        time.sleep(2)
        shell(f"am start -W --activity-clear-task -n {APP}/{CODE}.ui.MainActivity")
        time.sleep(1)
        if is_running():
            return
    raise AssertionError("the app doesn't start")


def call_state():
    """0 is idle, 1 rings, and 2 is a call."""
    states = re.findall(r"mCallState=(\d)", shell("dumpsys telephony.registry"))
    return int(states[0]) if states else 0


def is_asleep():
    return "mWakefulness=Asleep" in shell("dumpsys power")


def wake():
    shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard 2>/dev/null; input keyevent 82")
    until(lambda: not is_asleep(), "the screen is on")


def processes(name):
    """The old ps shows everyone without being told to."""
    lines = (shell("ps -A 2>/dev/null") + "\n" + shell("ps")).splitlines()
    return {line.split()[1] for line in lines if name in line}


def start_shizuku():
    folder = shell(f"pm path {SHIZUKU}").splitlines()[0].removeprefix("package:").rsplit("/", 1)[0]
    said = shell(f"$(ls {folder}/lib/*/libshizuku.so)")
    until(lambda: processes("shizuku") and re.search("server", shell("ps -A 2>/dev/null; ps")), f"Shizuku runs, which said {said}")


def tells_pause():
    return PAUSED in shell("dumpsys notification --noredact")


# The checks

def check_calls(computer, version):
    assert [computer.call(action) for action in ("answer", "decline", "hangUp")] == ["late"] * 3
    ok("Nothing is done when there's no call")

    adb("emu", "gsm", "call", "5550134")
    until(lambda: call_state() == 1, "it rings")
    computer.expect("kdeconnect.telephony", lambda b: b.get("event") == "ringing")
    result = computer.call("hangUp")
    assert result == "late", result
    # Nobody is faster than that, and the emulator may still be about to ring.
    time.sleep(1)
    result = computer.call("answer")
    assert result == "done", result
    until(lambda: call_state() == 2, "it's answered")
    ok("Answered a call")

    time.sleep(3)
    said = adb("emu", "gsm", "call", "5550135")
    try:
        until(lambda: call_state() == 1, "a second one rings")
        time.sleep(1)
        result = computer.call("decline")
        assert result == "busy", result
        ok("Left a second call alone")
    except TimeoutError:
        print(f"  This emulator has no second call: {said}")
    adb("emu", "gsm", "cancel", "5550135", check=False)
    until(lambda: call_state() == 2, "the first call goes on")
    result = computer.call("call", "+14155550134")
    assert result == "busy", result
    ok("Didn't cut anybody off")

    result = computer.call("hangUp")
    assert result == "done", result
    until(lambda: call_state() == 0, "it's over")
    ok("Hung up")

    adb("emu", "gsm", "call", "5550136")
    until(lambda: call_state() == 1, "it rings again")
    time.sleep(1)
    # It rang while the hang-up tone was still playing, which looks like a call.
    result = computer.call("decline")
    assert result == "done", result
    until(lambda: call_state() == 0, "it's declined")
    ok("Declined a call")

    for number in ("*21#", "911", "112", "nobody"):
        assert computer.call("call", number) == "failed", number
    assert call_state() == 0
    ok("Refused codes and emergency numbers")
    # Newer phones take a while to put the declined call away.
    end = time.time() + 15
    while (result := computer.call("call", "+14155550134")) == "busy" and time.time() < end:
        time.sleep(1)
    assert result == "done", result
    try:
        until(lambda: call_state() == 2, "it calls", 10)
    except TimeoutError:
        # Over again before we looked?
        assert "DIALING" in shell("dumpsys telecom"), "it didn't call"
    time.sleep(1)
    result = computer.call("hangUp")
    # Some emulators end calls to nobody by themselves.
    assert result == "done" or result == "late" and call_state() == 0, result
    until(lambda: call_state() == 0, "the own call is over")
    ok("Called somebody")


def has_lock_screen():
    """Emulators come without one. Android 8 and later can be told to have it."""
    shell("locksettings set-disabled false")
    return "false" in shell("locksettings get-disabled")


def check_lock(computer, how):
    locks = has_lock_screen()
    wake()
    computer.forget()
    start = time.time()
    computer.send("kdeconnect.lock.request", setLocked=True)
    result = computer.expect("kdeconnect.lock", lambda b: "lockResult" in b)
    took = time.time() - start
    assert result["lockResult"] is True, result
    until(is_asleep, "the screen is off")
    state = computer.expect("kdeconnect.lock", lambda b: "isLocked" in b, what="that says whether it's locked")
    assert state["isLocked"] is True or not locks, state
    if not locks:
        print("  This emulator has no lock screen, only its screen went off")
    ok(f"Locked it through {how} in {took:.1f} s")
    wake()


def check_copy(computer):
    """Copies a name in the contacts app. Not every image has one that lets us."""
    text = f"Copied {uuid.uuid4().hex[:6]}"
    shell(f"am start -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact --es name '{text}'")
    field = None
    for _ in range(12):
        time.sleep(1.5)
        screen = shell("uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml")
        nodes = re.findall(r'<node [^>]*?text="([^"]*)"[^>]*?class="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', screen)
        field = next((node for node in nodes if node[1].endswith("EditText") and node[0]), None)
        if field:
            break
        button = next((node for node in nodes if re.fullmatch("(?i)allow|ok|cancel|skip|don.t allow|while using the app", node[0])), None)
        if button:
            shell(f"input tap {(int(button[2]) + int(button[4])) // 2} {(int(button[3]) + int(button[5])) // 2}")
    if not field:
        print(f"  Found nothing to copy: {sorted({node[0] for node in nodes if node[0]})[:12]}")
        return
    computer.forget()
    shell(f"input tap {(int(field[2]) + int(field[4])) // 2} {(int(field[3]) + int(field[5])) // 2}")
    time.sleep(1)
    shell("input keycombination 113 29; input keycombination 113 31")
    copied = computer.expect("kdeconnect.clipboard", what="after a copy")["content"]
    assert copied and copied in text, (copied, text)
    ok("What was copied in another app arrived")


def check_apps(computer):
    computer.send("kdeconnect.domo.apps.request")
    apps = computer.expect("kdeconnect.domo.apps", lambda b: "apps" in b)["apps"]
    assert any(app["component"].startswith(APP + "/") and app["name"] == "Domo" for app in apps), apps
    assert all(app["name"] and app["updated"] >= 0 for app in apps), apps
    wanted = [app["component"] for app in apps][:40]
    computer.send("kdeconnect.domo.apps.request", icons=wanted)
    computer.expect("kdeconnect.domo.apps", lambda b: b.get("icons") == wanted)
    where, size = computer.payload
    adb("forward", f"tcp:{SIDE_PORT}", f"tcp:{where['port']}")
    with secure(computer, SIDE_PORT) as stream:
        data = Control.read(stream, size)
    parts = []
    while data:
        length, = struct.unpack(">I", data[:4])
        parts.append(data[4:4 + length])
        data = data[4 + length:]
    assert parts[0::3] == [name.encode() for name in wanted], parts[0::3]
    assert all(icon.startswith(b"\x89PNG") for icon in parts[2::3])
    ok(f"Got {len(apps)} apps, and their icons in {size // 1024} KB")


def control_state(computer, test=lambda body: True, within=20.0, **question):
    with computer.arrived:
        computer.packets[:] = [p for p in computer.packets if p["type"] != "kdeconnect.domo.control"]
    computer.send("kdeconnect.domo.control.request", **question)
    return computer.expect("kdeconnect.domo.control", test, within)


def allow_control(computer, version):
    """While adb may do what only somebody at the phone can."""
    state = control_state(computer)
    assert state["isAllowed"] is False and "port" not in state, state
    control_state(computer, ask=True)
    until(lambda: "Let Check control this phone?" in shell("dumpsys notification --noredact"), "the phone asks")
    shell(f"am broadcast -n {APP}/{CODE}.plugins.control.ControlReceiver -a {CODE}.plugins.control.allow -d domo:{computer.id}")
    state = control_state(computer, lambda b: b["isAllowed"])
    assert "port" not in state and state["shizuku"] in ("stopped", "denied"), state
    ok("The phone asked, and was told to allow it")


def check_tiles(computer):
    """Once it's allowed to control the phone."""
    def tiles(test, **request):
        computer.packets[:] = [p for p in computer.packets if p["type"] != "kdeconnect.domo.tiles"]
        if request.pop("quietly", None) is None:
            computer.send("kdeconnect.domo.tiles.request", **request)
        return computer.expect("kdeconnect.domo.tiles", test, 15)

    before = tiles(lambda b: True)["states"]
    start = time.time()
    after = tiles(lambda b: b["states"]["rotate"] != before["rotate"] or "failed" in b, tile="rotate", isOn=not before["rotate"])
    assert "failed" not in after, after
    took = time.time() - start
    # Somebody changes it back on the phone.
    computer.packets[:] = [p for p in computer.packets if p["type"] != "kdeconnect.domo.tiles"]
    shell(f"settings put system accelerometer_rotation {int(before['rotate'])}")
    tiles(lambda b: b["states"]["rotate"] == before["rotate"], quietly=True)
    ok(f"Tells {len(before)} quick tiles, switched one in {took:.1f} s, and noticed a change on the phone")


def check_pointer(computer):
    """The computer's mouse, with the accessibility service off."""
    shell("am start -W -a android.settings.SETTINGS")
    until(lambda: "settings" in shell("dumpsys window | grep mCurrentFocus").lower(), "the settings are open")
    time.sleep(2)
    computer.send("kdeconnect.mousepad.request", dx=5, dy=5)
    computer.send("kdeconnect.mousepad.request", middleclick=True)
    until(lambda: "settings" not in shell("dumpsys window | grep mCurrentFocus").lower(), "the mouse went home")
    ok("The mouse works through Shizuku")


def check_unlock():
    """What the Mac app does with a PIN that somebody types there."""
    def run(name, code=""):
        with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), f"unlock-{name}.sh")) as file:
            script = file.read()
        return subprocess.run(["adb", "shell", script], input=code, capture_output=True, text=True, timeout=60).stdout.split()[-1]

    shell("settings put secure lock_screen_lock_after_timeout 0; locksettings set-pin 1379")
    try:
        shell("input keyevent KEYCODE_SLEEP")
        time.sleep(3)
        assert run("wake") == "deviceLocked=1", "it isn't locked"
        assert run("enter", "2468\n") == "deviceLocked=1", "a wrong PIN opens it"
        assert run("wake") == "deviceLocked=1"
        start = time.time()
        assert run("enter", "1379\n") == "deviceLocked=0", "the right PIN doesn't open it"
        ok(f"Unlocked it with its PIN in {time.time() - start:.1f} s, and not with another")
    finally:
        shell("locksettings clear --old 1379; settings delete secure lock_screen_lock_after_timeout")
        wake()


def check_revival(computer):
    """Like phones that end apps to save power."""
    until(lambda: processes(f"{APP}:keeper"), "somebody watches over the app")
    pid = shell(f"pidof {APP}").split()
    # adb isn't root by now, and would end Shizuku if it became that.
    shell(f"su 0 kill -9 {' '.join(pid)}")
    until(lambda: not set(shell(f"pidof {APP}").split()) & set(pid), "the app is gone", 5)
    until(lambda: set(shell(f"pidof {APP}").split()) - set(pid), "the app is back", 40)
    computer.connect()
    computer.expect("kdeconnect.lock")
    ok("The app came back after it was killed")
    # Android itself brings back whoever may read notifications.
    shell(f"cmd notification disallow_listener {APP}/{CODE}.plugins.notifications.NotificationReceiver")
    shell(f"am force-stop {APP}")
    time.sleep(12)
    assert not shell(f"pidof {APP}"), "it doesn't stay away"
    ok("It stays away once somebody stopped it")


def check_control(computer, version, scrcpy, folder):
    port = control_state(computer, lambda b: "port" in b, 30)["port"]
    check_tiles(computer)
    check_pointer(computer)
    control = Control(computer, port)
    start = time.time()
    assert control.shell("id -un; echo oh >&2; exit 3") == ("shell", "oh", 3)
    first = time.time() - start
    start = time.time()
    for _ in range(10):
        control.shell(":")
    ok(f"Commands run as adb's user: the first took {first * 1000:.0f} ms, others {(time.time() - start) * 100:.0f} ms")

    stranger = Computer(folder, "stranger")
    try:
        control.open("shell,v2,raw:id", stranger)
    except (OSError, EOFError):
        ok("A stranger gets nothing")
    else:
        raise AssertionError("a stranger got in")
    try:
        control.open("reboot:")
    except PermissionError as reason:
        assert "unknown" in str(reason)

    with control.open("shell,v2,raw:cat") as stream:
        times = []
        for _ in range(100):
            start = time.time()
            stream.sendall(struct.pack("<BI", 0, 1) + b"\n")
            assert control.packet(stream) == (1, b"\n")
            times.append(time.time() - start)
        ok(f"There and back takes {sorted(times)[50] * 1000:.1f} ms")
        assert "can control this phone" in shell("dumpsys notification --noredact"), "it doesn't show"
    ok("The phone shows that it's in use")

    size = 64 << 20
    start = time.time()
    with control.open(f"shell,v2,raw:head -c {size} /dev/zero") as stream:
        came = 0
        while (packet := control.packet(stream))[0] != 3:
            came += len(packet[1])
    assert came == size, came
    ok(f"{size / (time.time() - start) / 1e6:.0f} MB/s from the phone")

    with open(scrcpy, "rb") as file:
        data = file.read()
    place = "/data/local/tmp/check/scrcpy.jar"
    control.push(place, data)
    control.push(place, data)
    assert control.shell(f"wc -c < {place}")[0] == str(len(data))
    ok("Pushed a file")
    check_scrcpy(control, place)

    helper = processes(f"{APP}:control")
    assert helper, "no helper"
    shell(f"kill -9 {' '.join(helper)}")
    time.sleep(1)
    assert control.shell("echo back")[0] == "back"
    ok("The helper came back after it was killed")
    return control


def check_scrcpy(control, place):
    """The picture of the phone's screen, without adb having any part in it."""
    wake()
    command = (f"CLASSPATH={place} exec app_process / com.genymobile.scrcpy.Server 5.2 scid=0000beef log_level=info tunnel_forward=true "
               "send_dummy_byte=false send_device_meta=false cleanup=false clipboard_autosync=false audio=false max_size=640 video_bit_rate=1000000")
    server = control.open(f"shell,v2,raw:{command}")
    start, video = time.time(), None
    while video is None:
        try:
            video = control.open("localabstract:scrcpy_0000beef")
        except PermissionError as reason:
            if time.time() - start > 20:
                server.settimeout(1)
                said = b""
                try:
                    while True:
                        said += control.packet(server)[1]
                except (OSError, EOFError):
                    raise AssertionError(f"scrcpy doesn't answer: {reason}; it said {said.decode()}")
            time.sleep(0.1)
    touch = control.open("localabstract:scrcpy_0000beef")
    assert control.read(video, 4) == b"h264"
    picture = control.read(video, 4000)
    assert b"\x00\x00\x00\x01" in picture, picture[:64]
    ok(f"scrcpy sent the screen's picture within {time.time() - start:.1f} s")
    for stream in (touch, video, server):
        stream.close()
    until(lambda: not re.search("com.genymobile.scrcpy", shell("ps -A -o ARGS 2>/dev/null")), "scrcpy ends with its connections")


def check_setup(version):
    """Shizuku allows all that's missing at the touch of a button."""
    wake()
    shell(f"am start -W -n {APP}/{CODE}.ui.setup.SetupActivity")
    button = None
    for _ in range(12):
        time.sleep(1.5)
        screen = shell("uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml")
        button = re.search(r'text="Allow everything"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', screen)
        if button:
            break
    assert button, f"no button: {re.findall('text=.([^\"]+)', screen)}"
    left, top, right, bottom = map(int, button.groups())
    shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
    until(lambda: APP in shell("settings get secure enabled_notification_listeners"), "it may read notifications")
    until(lambda: APP in shell("dumpsys deviceidle whitelist"), "it may run in the background")
    if version >= 30:
        until(lambda: "allow" in shell(f"cmd appops get {APP} MANAGE_EXTERNAL_STORAGE"), "it may read files")
    if version >= 35:
        until(lambda: "allow" in shell(f"cmd appops get {APP} RECEIVE_SENSITIVE_NOTIFICATIONS"), "it may see login codes")
    for permission in ("READ_SMS", "SEND_SMS", "READ_CONTACTS"):
        until(lambda: re.search(f"android.permission.{permission}: granted=true", shell(f"dumpsys package {APP}")), f"it has {permission}")
    shell("input keyevent KEYCODE_HOME")
    ok("Shizuku allowed everything that was missing")


def check_shizuku(computer, version, scrcpy, folder):
    become("shell")
    shell(f"pm grant {APP} {SHIZUKU_PERMISSION}")
    start_shizuku()
    restart_app()
    computer.connect()
    if not computer.lock_state()["canLock"]:
        computer.expect("kdeconnect.lock", lambda b: b.get("canLock") is True, 30, "that says it can be locked")
    until(lambda: processes(MONITOR), "the clipboard's monitor runs")
    ok("Shizuku runs, and the clipboard's monitor with it")
    check_control(computer, version, scrcpy, folder)
    check_setup(version)
    check_lock(computer, "Shizuku")
    if version >= 31:
        check_copy(computer)

    for round in ("", " again"):
        old = processes(MONITOR)
        shell(f"kill -9 {' '.join(old)}")
        until(lambda: processes(MONITOR) - old, f"another monitor{round}")
        time.sleep(3)
    ok("The monitor came back both times it was killed")

    # Like on a real phone when its USB mode changes.
    computer.forget()
    become("root")
    computer.connect()
    assert not processes("shizuku_server") and not processes("shizuku_plus_server"), "Shizuku has survived"
    until(lambda: not processes(MONITOR), "the monitor is gone")
    assert computer.lock_state()["canLock"] is False
    assert "port" not in control_state(computer), "it offers control without Shizuku"
    ok("Shizuku ended together with the phone's adb, and it can't be locked now")
    if version >= 29:
        assert not tells_pause()
        # In its first five minutes, a phone may still be about to start it.
        uptime = float(shell("cat /proc/uptime").split()[0])
        until(tells_pause, "the phone says that the clipboard isn't synced", max(0, 300 - uptime) + 80)
        ok("The phone says so")
    else:
        time.sleep(50)
        assert not tells_pause(), "it has no reason to, there"

    become("shell")
    computer.connect()
    computer.forget()
    start_shizuku()
    computer.expect("kdeconnect.lock", lambda b: b.get("canLock") is True, 40, "that says it can be locked again")
    until(lambda: processes(MONITOR), "the monitor is back with Shizuku")
    until(lambda: not tells_pause(), "nothing's said anymore")
    check_lock(computer, "Shizuku, again,")
    port = control_state(computer, lambda b: "port" in b, 30)["port"]
    assert Control(computer, port).shell("echo again")[0] == "again"
    ok("All is well again once Shizuku is back")


def main(app, shizuku, scrcpy):
    version = int(shell("getprop ro.build.version.sdk"))
    print(f"Android {shell('getprop ro.build.version.release')}", flush=True)
    adb("install", "-r", shizuku)
    adb("install", "-r", app)
    shell("settings put global stay_on_while_plugged_in 0; svc power stayon false")

    with tempfile.TemporaryDirectory() as folder:
        become("root")
        shell(f"am start -W --activity-clear-task -n {APP}/{CODE}.ui.MainActivity")
        until(lambda: "preferences" in shell(f"ls /data/data/{APP}/shared_prefs"), "the app's settings", 40)
        time.sleep(3)
        shell(f"am force-stop {APP}")
        computer = Computer(folder)
        computer.pair(folder)

        restart_app()
        phone = computer.connect()
        assert {"kdeconnect.callcontrol.request", "kdeconnect.lock.request"} <= set(phone["incomingCapabilities"])
        state = computer.expect("kdeconnect.lock")
        assert state["canLock"] is False and "isLocked" in state, state
        computer.send("kdeconnect.lock.request", setLocked=True)
        assert computer.expect("kdeconnect.lock", lambda b: "lockResult" in b)["lockResult"] is False
        assert not is_asleep()
        time.sleep(3)
        assert not [p for p in computer.packets if p["type"] == "kdeconnect.callcontrol"], "it offers calls without permission"
        ok("Connected, and nothing is offered that isn't allowed")

        for permission in ("READ_PHONE_STATE", "CALL_PHONE", "ANSWER_PHONE_CALLS", "READ_CALL_LOG", "READ_CONTACTS", "POST_NOTIFICATIONS"):
            shell(f"pm grant {APP} android.permission.{permission} 2>/dev/null")
        if version < 26:
            shell(f"settings put secure enabled_notification_listeners {APP}/{CODE}.plugins.notifications.NotificationReceiver")
        restart_app()
        computer.connect()
        assert computer.expect("kdeconnect.callcontrol")["canControl"] is True
        ok("With the permissions it offers calls")
        check_calls(computer, version)

        # One that knows nothing of the new packets.
        computer.connect(["kdeconnect.clipboard"], ["kdeconnect.clipboard"])
        time.sleep(4)
        assert not {p["type"] for p in computer.packets} - {"kdeconnect.clipboard", "kdeconnect.clipboard.connect"}, computer.packets
        ok("Other computers aren't bothered")

        if version >= 28:
            shell(f"settings put secure enabled_accessibility_services {APP}/{CODE}.KdeConnectAccessibilityService; "
                  "settings put secure accessibility_enabled 1")
            computer.connect()
            until(lambda: computer.lock_state()["canLock"], "the accessibility service is on", 30)
            check_lock(computer, "accessibility")
            shell("settings delete secure enabled_accessibility_services; settings put secure accessibility_enabled 0")

        # As a computer that knows everything again.
        computer.connect()
        check_apps(computer)
        allow_control(computer, version)
        check_shizuku(computer, version, scrcpy, folder)
        check_unlock()
        check_revival(computer)
        computer.disconnect()

    crashes = [line for line in shell("logcat -b crash -d").splitlines() if APP in line and "FATAL" not in line]
    assert not [line for line in crashes if f"Process: {APP}" in line], "\n".join(crashes)
    print("Everything works.")


if __name__ == "__main__":
    main(*sys.argv[1:4])
