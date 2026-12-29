#!/usr/bin/env python3
"""Ride a bus on an Android emulator, with the phone locked in a pocket.

    python3 tooling/e2e/ride.py app.apk out/

Installs the release APK, checks a preview, then starts a live ride through the
real permission dialogs, feeds GPS fixes along the route and turns the screen
off. On the way a phone call comes in, and later the rider presses pause on the
headphones for a while. At the terminus the rider starts the way back while
talking on the phone. The app reports what it does as `[tramio] event {json}`
lines in logcat. Fails unless every story plays, in order, with the screen off,
and nothing is told during the calls or the pause.

Google's "Location Accuracy" dialog opens after the start. On Android 17 the
rider accepts it. On Android 16 location is off to begin with, the rider leaves
the dialog alone, switches location on in the quick settings and locks the phone.
"""

import json
import math
import random
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = "app.tramio.client"
ROUTE = "warsaw-bus-713-716-west"
BACK = "warsaw-bus-713-716-east"
SPEED_MPS = 11.0
STOP_SEC = 10
HOLD_SEC = 45  # longer than the app waits for a recording that stopped by itself

apk, out = Path(sys.argv[1]), Path(sys.argv[2])
out.mkdir(parents=True, exist_ok=True)
started = time.time()
events: list[dict] = []
failures: list[str] = []


def crashed() -> str | None:
    """The first line that tells the app died, in Java or in native code."""
    log = (out / "logcat.txt").read_text(errors="replace") if (out / "logcat.txt").exists() else ""
    ours = rf"Fatal signal .*\({re.escape(PACKAGE[-15:])}\)|>>> {re.escape(PACKAGE)} <<<"
    java = rf"FATAL EXCEPTION[^\n]*\n[^\n]*Process: {re.escape(PACKAGE)}"
    hit = re.search(f"{ours}|{java}", log)
    return hit[0] if hit else None


def say(message: str) -> None:
    print(f"[{time.time() - started:6.1f}] {message}", flush=True)


def adb(*args: str, timeout: float = 60, check: bool = False) -> str:
    done = subprocess.run(["adb", *args], capture_output=True, timeout=timeout, check=check)
    return done.stdout.decode(errors="replace")


def check(ok: bool, message: str) -> bool:
    say(("ok    " if ok else "FAIL  ") + message)
    if not ok:
        failures.append(message)
    return ok


# ── Log ───────────────────────────────────────────────────────────────────────


def follow_log() -> None:
    adb("logcat", "-c")
    process = subprocess.Popen(["adb", "logcat", "-v", "time"], stdout=subprocess.PIPE)
    with (out / "logcat.txt").open("wb") as full:
        for line in process.stdout:
            full.write(line)
            hit = re.search(rb"\[tramio\] (\S+) ?(\{.*\})?", line)
            if hit:
                event = {"event": hit[1].decode(), "at": time.time() - started}
                event |= json.loads(hit[2]) if hit[2] else {}
                events.append(event)
                say(f"  app: {hit[1].decode()} {(hit[2] or b'').decode()}")


def wait_for(name: str, since: int = 0, timeout: float = 60, **fields) -> dict | None:
    deadline = time.time() + timeout
    while time.time() < deadline:
        for event in events[since:]:
            if event["event"] == name and all(event.get(k) == v for k, v in fields.items()):
                return event
        time.sleep(0.3)
    return None


# ── Screen ────────────────────────────────────────────────────────────────────


def screenshot(name: str) -> None:
    png = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=30)
    (out / f"{name}.png").write_bytes(png.stdout)


def nodes() -> list[dict]:
    dump = adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=40)
    end = dump.rfind("</hierarchy>")
    if end < 0:
        return []
    root = ET.fromstring(dump[dump.index("<?xml") : end + len("</hierarchy>")])
    return [n.attrib for n in root.iter("node")]


def find(pattern: str, timeout: float = 20) -> dict | None:
    """A visible element whose id or text matches."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        for node in nodes():
            if any(re.fullmatch(pattern, node.get(k, "")) for k in ("resource-id", "text")):
                return node
        time.sleep(0.5)
    return None


def tap(pattern: str, timeout: float = 20, optional: bool = False) -> bool:
    node = find(pattern, timeout)
    if node is None:
        if not optional:
            screenshot(f"missing-{re.sub(r'[^a-z0-9]+', '-', pattern.lower())[:40]}")
            check(False, f"could not find {pattern!r} on the screen")
        return False
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node["bounds"]))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    return True


def tap_until_gone(pattern: str, timeout: float = 20, optional: bool = False) -> None:
    """Android ignores a tap on a dialog that is still sliding in."""
    if not tap(pattern, timeout, optional):
        return
    for _ in range(5):
        time.sleep(1.5)
        screen = nodes()  # empty when the screen could not be read
        if screen and not any(re.fullmatch(pattern, n.get("resource-id", "")) for n in screen):
            return
        tap(pattern, 1, optional=True)


def stop_if_crashed() -> None:
    """Later steps only time out once the app is gone, so say why at once."""
    if crashed():
        screenshot("crash")
        finish()


def scroll_to(pattern: str) -> bool:
    """Bring an element into view, clear of the buttons at the bottom of the screen."""
    node = None
    for _ in range(12):
        node = find(pattern, timeout=2)
        if node and int(re.findall(r"\d+", node["bounds"])[3]) < 2050:
            return True
        adb("shell", "input", "swipe", "540", "1900", "540", "1100", "300")
        time.sleep(0.8)
    return node is not None


def screen_off() -> None:
    adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
    time.sleep(1)


def holds_wake_lock() -> bool:
    """Only locks held now. The dump also lists the history, written without quotes."""
    return "'tramio:ride'" in adb("shell", "dumpsys", "power")


# ── Vehicle ───────────────────────────────────────────────────────────────────


def metres(a, b) -> float:
    dy = (b[0] - a[0]) * 111_320
    dx = (b[1] - a[1]) * 111_320 * math.cos(math.radians(a[0]))
    return math.hypot(dx, dy)


class Vehicle:
    def __init__(self, route: dict):
        self.held = False
        self.line = route["polyline"]
        self.stops = [stop["alongRouteM"] for stop in route["stops"]]
        self.cum = [0.0]
        for a, b in zip(self.line, self.line[1:]):
            self.cum.append(self.cum[-1] + metres(a, b))

    def at(self, along: float):
        i = next((i for i, c in enumerate(self.cum) if c >= along), len(self.cum) - 1)
        if i == 0:
            return self.line[0]
        span = self.cum[i] - self.cum[i - 1] or 1
        t = min(1, max(0, (along - self.cum[i - 1]) / span))
        a, b = self.line[i - 1], self.line[i]
        return [a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])]

    def report(self, along: float, speed: float, aside: float = 0) -> None:
        """A GPS fix at that point of the line, or some metres north of it."""
        lat, lon = self.at(along)
        lat += (aside + random.gauss(0, 3)) / 111_320
        lon += random.gauss(0, 3) / 68_000
        knots = speed * 1.944
        adb("emu", "geo", "fix", f"{lon:.7f}", f"{lat:.7f}", "110", "9", f"{knots:.1f}")

    def drive(self, tick, until=lambda: False) -> None:
        along, waiting, next_stop = 0.0, 0, 1
        while along < self.cum[-1] and not until():
            began = time.time()
            if self.held:
                pass
            elif waiting > 0:
                waiting -= 1
            else:
                along = min(self.cum[-1], along + SPEED_MPS)
                if next_stop < len(self.stops) and along >= self.stops[next_stop]:
                    next_stop, waiting = next_stop + 1, STOP_SEC
            self.report(along, 0 if waiting or self.held else SPEED_MPS)
            tick(along)
            time.sleep(max(0, 1 - (time.time() - began)))


# ── The test ──────────────────────────────────────────────────────────────────


def preview(pois: list[str]) -> None:
    say("Preview")
    check(find("home", 60) is not None, "the home screen opens")
    tap("language-pl")
    time.sleep(1)
    screenshot("1-home")
    check(scroll_to(f"route-{ROUTE}"), "the route is listed")
    tap(f"route-{ROUTE}")
    time.sleep(6)
    screenshot("2-route")
    stop_if_crashed()
    check(scroll_to("preview-ride"), "the route offers a preview")
    mark = len(events)
    tap("preview-ride")
    first = wait_for("play", mark, 60)
    check(first is not None and first["source"] == "audio", "the preview plays a recording")
    time.sleep(6)
    screenshot("3-preview")
    if tap("preview-next", optional=True):
        check(wait_for("play", mark, 45, segment=f"{pois[1]}:pl") is not None, "it can jump ahead")
        time.sleep(3)
        screenshot("4-preview-next")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap("Zakończ|ZAKOŃCZ")
    check(wait_for("end", mark, 15) is not None, "the preview can be ended")
    tap("ended-home")


def allow_permissions() -> None:
    controller = "com.android.permissioncontroller:id/permission_allow"
    tap_until_gone(f"{controller}_foreground_only_button", 20)
    tap_until_gone(f"{controller}_button", 10, optional=True)


def set_location(on: bool) -> None:
    adb("shell", "cmd", "location", "set-location-enabled", "true" if on else "false")


def ride(pois: list[str], vehicle: Vehicle) -> None:
    say("Live ride")
    careless = int(adb("shell", "getprop", "ro.build.version.sdk")) < 37
    if not careless:
        vehicle.report(0, 0)
    check(scroll_to(f"route-{ROUTE}"), "the route is listed again")
    tap(f"route-{ROUTE}")
    if careless:
        set_location(False)
        tap("Close", 12, optional=True)  # Google warns that a lost phone cannot be found
    mark = len(events)
    tap("start-ride")
    allow_permissions()
    check(
        wait_for("background", mark, 30, mode="background") is not None,
        "the location service is running",
    )
    if careless:
        check(wait_for("gps", mark, 30, status="off") is not None, "the app sees that GPS is off")
        time.sleep(3)
        screenshot("5-location-off")
        set_location(True)
        deadline = time.time() + 90
        while time.time() < deadline and wait_for("gps", mark, 0.1, status="live") is None:
            vehicle.report(0, 0)  # the bus is still at the stop
            time.sleep(1)
        check(
            wait_for("gps", mark, 0.1, status="live") is not None,
            "the app finds its position once GPS is on",
        )
    else:
        tap("Turn on", 20)
    locked_at = []
    call = {"what": "the call", "from": 0.0, "to": 0.0, "mark": 0}
    button = {"what": "the pause button", "from": 0.0, "to": 0.0, "mark": 0}

    def hold(it: dict, begin: list[str], end: list[str]) -> None:
        """Interrupt the middle of a story and let it go on after HOLD_SEC."""
        now = time.time()
        telling = next((e for e in reversed(events) if e["event"] in ("play", "done")), None)
        if not it["from"]:
            story_age = time.time() - started - telling["at"] if telling else 0
            if locked_at and telling and telling["event"] == "play" and 5 < story_age < 12:
                it.update({"from": now, "mark": len(events)})
                vehicle.held = True  # so that no landmark is missed meanwhile
                adb(*begin)
                say(f"{it['what']} begins")
        elif not it["to"] and now - it["from"] > HOLD_SEC:
            adb(*end)
            it["to"] = now
            vehicle.held = False
            say(f"{it['what']} ends")
            screen_off()  # a call wakes the phone up

    def tick(along: float) -> None:
        if along > 900:
            hold(call, ["emu", "gsm", "call", "5551234"], ["emu", "gsm", "cancel", "5551234"])
        if call["to"] and along > 2000:
            press = ["shell", "cmd", "media_session", "dispatch"]
            hold(button, [*press, "pause"], [*press, "play"])
        if along > 150 and not locked_at:
            screenshot("5-ride")
            adb("shell", "dumpsys", "battery", "unplug")
            screen_off()
            power = adb("shell", "dumpsys", "power")
            check("mWakefulness=Awake" not in power, "the screen is off")
            check(holds_wake_lock(), "the ride holds a wake lock")
            adb("shell", "dumpsys", "deviceidle", "force-idle", "light")
            locked_at.append(len(events))

    vehicle.drive(tick)
    say("At the terminus")
    end = time.time() + 150
    while time.time() < end and wait_for("end", mark, 0.1) is None:
        vehicle.report(vehicle.cum[-1], 0)
        time.sleep(1)

    seen = events[mark:]
    played = [e["segment"].split(":")[0] for e in seen if e["event"] == "play"]
    finished = [e["segment"].split(":")[0] for e in seen if e["event"] == "done"]
    check(played == pois, f"every story started, in order ({len(played)} of {len(pois)})")
    check(finished == pois, f"every story played to its end ({len(finished)} of {len(pois)})")
    problems = [e for e in seen if e["event"] in ("audio-error", "audio-retry", "stalled")]
    check(not problems, "no audio problems")
    for it in (call, button):
        since = events[it["mark"] :]
        during = [e["event"] for e in since if e["at"] + started < it["to"] - 1]
        check("interrupted" in during, f"{it['what']} puts the story on hold")
        check("play" not in during, f"no new story starts during {it['what']}")
        check("stalled" not in during, f"no story is lost to {it['what']}")
        after = [e["event"] for e in since if e["at"] + started >= it["to"] - 1]
        check("resumed" in after, f"the story goes on after {it['what']}")
    dark = [e for e in events[locked_at[0] :] if e["event"] == "trigger"]
    check(
        len(dark) >= len(pois) - 2 and all(e["appState"] != "active" for e in dark),
        f"{len(dark)} stories were triggered with the screen off",
    )
    check(wait_for("arrived", mark, 1) is not None, "the ride ends by itself at the terminus")
    time.sleep(3)
    check(not holds_wake_lock(), "the wake lock is released")
    # The app stays bound to its stopped service, so look at what keeps it running.
    services = adb("shell", "dumpsys", "activity", "services", PACKAGE)
    check("isForeground=true" not in services, "the location service has stopped")

    adb("shell", "dumpsys", "deviceidle", "unforce")
    adb("shell", "dumpsys", "battery", "reset")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    time.sleep(3)
    if careless:
        tap("No thanks", 10, optional=True)
        time.sleep(2)
    screenshot("6-ended")


def ride_back(pois: list[str], vehicle: Vehicle) -> None:
    """The way home, in the same app session: the service has to start a second time.

    The rider is on the phone when the bus leaves. The first story cannot start, and
    its place is out of sight by the end of the call, so the second one is told.
    """
    say("The way back")
    tap("ended-home")
    vehicle.report(0, 0, aside=150)
    check(scroll_to(f"route-{BACK}"), "the way back is listed")
    tap(f"route-{BACK}")
    mark = len(events)
    tap("start-ride")
    check(
        wait_for("background", mark, 30, mode="background") is not None,
        "the location service runs again",
    )
    for _ in range(3):
        vehicle.report(0, 0, aside=150)
        time.sleep(1)
    adb("emu", "gsm", "call", "5551234")
    time.sleep(2)
    adb("emu", "gsm", "accept", "5551234")
    say("a call begins before the first story")
    screen_off()
    check(holds_wake_lock(), "the way back holds a wake lock")
    for _ in range(12):  # the bus stands at its first stop
        vehicle.report(0, 0)
        time.sleep(1)
    hung_up = []

    def names(kind: str) -> list[str]:
        return [e["segment"].split(":")[0] for e in events[mark:] if e["event"] == kind]

    def tick(along: float) -> None:
        if along > 480 and not hung_up:
            check(names("play")[:1] == pois[:1], "the first story comes up during the call")
            check(not names("done"), "nothing is told during that call")
            adb("emu", "gsm", "cancel", "5551234")
            hung_up.append(len(events))
            say("the call ends")

    vehicle.drive(tick, until=lambda: len(names("done")) >= 2)
    check(names("stalled") == pois[:1], "the story of a place out of sight is dropped")
    told = names("done")
    check(told[:2] == pois[1:3], f"the way back goes on with the next stories ({told[:2]})")


def stories(route_id: str) -> list[str]:
    data = ROOT / "packages/ui/src/routes/generated" / f"{route_id}.json"
    return [poi["id"] for poi in json.loads(data.read_text())["pois"]]


def route_of(route_id: str) -> dict:
    return json.loads((ROOT / "content" / "routes" / route_id / "route.json").read_text())


def main() -> None:
    pois = stories(ROUTE)

    adb("install", "-r", str(apk), timeout=240, check=True)
    adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
    # An emulator's own launcher may hang and cover the app. Our crashes are read from the log.
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    threading.Thread(target=follow_log, daemon=True).start()
    time.sleep(1)
    adb("shell", "monkey", "-p", PACKAGE, "-c", "android.intent.category.LAUNCHER", "1")
    preview(pois)
    ride(pois, Vehicle(route_of(ROUTE)))
    ride_back(stories(BACK), Vehicle(route_of(BACK)))

    finish()


def finish() -> None:
    crash = crashed()
    check(crash is None, "no crash" + (f": {crash}" if crash else ""))
    (out / "events.json").write_text(json.dumps(events, indent=1, ensure_ascii=False))
    say(f"{len(failures)} failure(s)")
    for failure in failures:
        say(f"  {failure}")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
