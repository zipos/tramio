#!/usr/bin/env python3
"""Ride a bus on an Android emulator, with the phone locked in a pocket.

    python3 tooling/ride_android.py app.apk out/ way.txt [due]

Installs the APK. If it carries no city, it has to say that its server does not answer,
begin over a network that costs money with the little it needs, and fetch the rest once
the network is free. Then the script goes through the real permission dialogs and starts moving along
bus 716 with the network switched off. The app has to find out by itself what it is
on. Without a network only the timetable can tell the lines on one road apart, so the
phone's clock is set to a moment when a 716 leaves: [due], in seconds since 1970. Then
the screen goes dark, a phone call comes in the middle of a story, and later the rider
presses pause on the headphones. The app reports what it does in the log under the tag
"tramio". Fails unless the app finds the line, tells stories before their places have gone
by, one at a time, none during the call or the pause and the interrupted ones to the end,
and the ride ends by itself at the terminus.
"""

import bisect
import json
import math
import os
import random
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "app.tramio"
SPEED_MPS = 11.0
STOP_EVERY_M, STOP_SEC = 550, 10
HOLD_SEC = 45
RIDE_NOW = "I'm on it now"

apk, out = Path(sys.argv[1]), Path(sys.argv[2])
way = [tuple(map(float, row.split(","))) for row in Path(sys.argv[3]).read_text().split()]
due = int(sys.argv[4]) if len(sys.argv) > 4 else None
out.mkdir(parents=True, exist_ok=True)
started = time.time()
events: list[dict] = []
failures: list[str] = []


def crashed() -> str | None:
    """The first line that tells the app died, in Java or in native code."""
    log = (out / "logcat.txt").read_text(errors="replace") if (out / "logcat.txt").exists() else ""
    ours = rf">>> {re.escape(PACKAGE)} <<<|ANR in {re.escape(PACKAGE)}"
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
        screenshot(f"fail-{len(failures)}")
    return ok


def follow_log() -> None:
    adb("logcat", "-c")
    process = subprocess.Popen(["adb", "logcat", "-v", "time"], stdout=subprocess.PIPE)
    with (out / "logcat.txt").open("wb") as full:
        for line in process.stdout:
            full.write(line)
            hit = re.search(rb"I/tramio *\( *\d+\): (\S+) ?(.*)", line)
            if hit:
                events.append({"event": hit[1].decode(), "detail": hit[2].decode().strip(), "at": time.time()})
                say(f"  app: {hit[1].decode()} {hit[2].decode().strip()}")


def wait_for(name: str, since: int = 0, timeout: float = 60) -> dict | None:
    deadline = time.time() + timeout
    while time.time() < deadline:
        for event in events[since:]:
            if event["event"] == name:
                return event
        time.sleep(0.3)
    return None


def screenshot(name: str) -> None:
    try:
        png = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=30)
        (out / f"{name}.png").write_bytes(png.stdout)
    except subprocess.TimeoutExpired:
        say(f"no picture of {name}")


def set_clock(at: int) -> None:
    adb("shell", "date", f"@{at}")
    now = adb("shell", "date", "+%s").strip()
    check(now.isdigit() and abs(int(now) - at) < 20, f"the phone's clock is set ({now} for {at})")


def nodes(tries: int = 3) -> list[dict]:
    """What is on the screen. Android gives up reading a screen that moves, so it is asked again."""
    for _ in range(tries):
        dump = adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=40)
        end = dump.rfind("</hierarchy>")
        if end >= 0:
            root = ET.fromstring(dump[dump.index("<?xml") : end + len("</hierarchy>")])
            found = [n.attrib for n in root.iter("node")]
            hung = next((n for n in found if n.get("resource-id") == "android:id/aerr_close"), None)
            if hung is None:
                return found
            say("Closing what the emulator says about a program of its own that hangs")
            press(hung)
            time.sleep(1)
            continue
        time.sleep(0.5)
    return []


def find(pattern: str, timeout: float = 20) -> dict | None:
    """A visible element whose id or text matches."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        for node in nodes():
            if any(re.fullmatch(pattern, node.get(k, "")) for k in ("resource-id", "text", "content-desc")):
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
    press(node)
    return True


def press(node: dict) -> None:
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node["bounds"]))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def top(node: dict) -> int:
    return int(re.findall(r"\d+", node["bounds"])[1])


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


def screen_off() -> None:
    adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
    time.sleep(1)


def holds_wake_lock() -> bool:
    """Only locks held now. The dump also lists the history, written without quotes."""
    return "'tramio:ride'" in adb("shell", "dumpsys", "power")


def metres(a, b) -> float:
    dy = (b[0] - a[0]) * 111_320
    dx = (b[1] - a[1]) * 111_320 * math.cos(math.radians(a[0]))
    return math.hypot(dx, dy)


class Vehicle:
    """Moves along the line in its own thread, one position a second."""

    def __init__(self) -> None:
        self.cum = [0.0]
        for a, b in zip(way, way[1:]):
            self.cum.append(self.cum[-1] + metres(a, b))
        self.along = 0.0
        self.track = [(0.0, 0.0)]
        self.go = self.held = False
        threading.Thread(target=self.run, daemon=True).start()

    @property
    def length(self) -> float:
        return self.cum[-1]

    def at(self, along: float):
        i = next((i for i, c in enumerate(self.cum) if c >= along), len(self.cum) - 1)
        if i == 0:
            return way[0]
        t = min(1, max(0, (along - self.cum[i - 1]) / (self.cum[i] - self.cum[i - 1] or 1)))
        a, b = way[i - 1], way[i]
        return a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])

    def then(self, moment: float) -> float:
        """How far along it was at that time."""
        return self.track[bisect.bisect(self.track, (moment, math.inf)) - 1][1]

    def past(self, spot, along: float) -> float:
        """Metres from the point of the road that is level with [spot] to [along]. Corners can be a mile apart."""
        level = []
        for start, a, b in zip(self.cum, way, way[1:]):
            long = metres(a, b)
            t = 0.0
            if long:
                dx = math.cos(math.radians(a[0])) ** 2
                dot = (spot[0] - a[0]) * (b[0] - a[0]) + (spot[1] - a[1]) * (b[1] - a[1]) * dx
                t = min(1, max(0, dot * 111_320**2 / long**2))
            level.append((metres(spot, (a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]))), start + t * long))
        nearest = min(level)[0]
        return along - min((c for d, c in level if d < nearest + 5), key=lambda c: abs(along - c))

    def run(self) -> None:
        waiting, next_stop = 0, STOP_EVERY_M
        while True:
            began = time.time()
            moving = self.go and not self.held and waiting == 0
            if moving:
                self.along = min(self.length, self.along + SPEED_MPS)
                if self.along >= next_stop:
                    next_stop, waiting = next_stop + STOP_EVERY_M, STOP_SEC
            elif waiting:
                waiting -= 1
            self.track.append((began, self.along))
            lat, lon = self.at(self.along)
            lat += random.gauss(0, 3) / 111_320
            lon += random.gauss(0, 3) / 68_000
            knots = SPEED_MPS * 1.944 if moving else 0
            adb("emu", "geo", "fix", f"{lon:.7f}", f"{lat:.7f}", "110", "9", f"{knots:.1f}")
            time.sleep(max(0, 1 - (time.time() - began)))


def record(story: str, file: str = "story.json") -> dict:
    return json.loads((ROOT / "content/stories" / story / file).read_text())


def place(story: str):
    p = record(story)["place"]
    return p["lat"], p["lon"]


def text_of(story: str) -> str:
    """As it stands on the screen: "{1924|nineteen twenty-four}" is written one way and spoken the other."""
    text = record(story)["text"]["en"]
    return re.sub(r"\{([^|}]*)\|[^}]*\}", r"\1", text)


def shows(text: str) -> bool:
    """The first words are enough: the rest may be further down."""
    words = " ".join(text.split()[:5])
    for _ in range(4):
        if any(words in " ".join(n["text"].split()) for n in nodes()):
            return True
        time.sleep(1)
    return False


def metered(on: bool) -> None:
    adb("shell", "cmd", "netpolicy", "set", "metered-network", "AndroidWifi", str(on).lower())


def arrive() -> None:
    """The first start of an app without a city, first with no network at all."""
    if wait_for("no-city", 0, 60) is None:
        say("The app carries its city")
        return
    check(find("The server does not answer", 30) is not None, "without a network the app says what is missing")
    screenshot("0-no-server")
    metered(True)
    adb("shell", "svc", "wifi", "enable")
    if not check(wait_for("city", 0, 120) is not None, "it goes on by itself when there is a network"):
        finish()
    check(find("Allow location", 40) is not None, "it begins with the little it needs")
    time.sleep(8)
    screenshot("0-streamed")
    check(not any(e["event"] == "whole-city" for e in events), "over mobile data it does not fetch everything")
    log = Path(os.environ.get("PACK_LOG", "/nowhere"))
    if log.exists():
        rows = log.read_text().splitlines()
        check(any(".pmtiles" in r and '" 206 ' in r for r in rows), "it takes single tiles out of the map on the server")
        say(f"  {sum(int(r.split('" ')[1].split()[1]) for r in rows) / 1e6:.1f} MB so far")
    metered(False)
    # The map is the last and largest file. Whoever leaves the house meanwhile must not get it over mobile data.
    deadline = time.time() + 120
    while not (half := ".pmtiles.part" in adb("shell", "ls", f"/data/data/{PACKAGE}/files/city")) and time.time() < deadline:
        time.sleep(0.5)
    if check(half, "over Wi-Fi it begins with the rest"):
        metered(True)
        check(wait_for("whole-city", 0, 20) is None, "back on mobile data it stops in the middle of a file")
        metered(False)
    check(wait_for("whole-city", 0, 180) is not None, "over Wi-Fi again it fetches everything")
    check(offline(), "the network is off again")


def begin(vehicle: Vehicle) -> None:
    say("Boarding")
    check(find("Allow location", 90) is not None, "the app opens and asks for location")
    time.sleep(5)
    screenshot("1-welcome")
    tap("Allow location")
    tap_until_gone("com.android.permissioncontroller:id/permission_allow_foreground_only_button", 20)
    check(find(r"What are you riding\?|You seem to be on|You are on", 40) is not None, "it says that the line will show up")
    time.sleep(6)
    screenshot("2-looking")
    if due:
        set_clock(due + 45)  # buses leave a little late
    vehicle.go = True
    mark = len(events)
    if check(find("Start", 200) is not None, "the app finds a line by itself, without a network"):
        # From here on it is about reading and tapping, and a slow emulator takes minutes for that. The bus waits, or half
        # the stories are behind it.
        vehicle.held = True
        # The screen moves while the card comes in, so it is read until the heading of the card is there.
        offered: list[dict] = []
        for _ in range(15):
            time.sleep(2)
            screen = [n for n in nodes() if n["text"]]
            heading = next((top(n) for n in screen if re.fullmatch("You seem to be on|You are on", n["text"])), None)
            if heading is not None:
                # What is offered, without the numbers of the vehicles on the map above it.
                offered = [n for n in screen if top(n) >= heading]
                break
        screenshot("3-found")
        check(bool(offered), "the card says what it has found")
        texts = [n["text"] for n in offered]
        say(f"it offers {texts[:14]}")
        # Several lines share this road, and without live data only the timetable can say which one
        # came. So another line may look likelier, but this one has to be among them.
        if due:
            check("716" in texts, "716 is among them")
        best = next((t for t in texts if re.fullmatch(r"[0-9NLE·-]{1,9}", t)), "")
        if best == "716":
            say("It is right at once")
            tap("Start")
        elif "716" in texts:
            say(f"It says {best}, and offers 716 as another one")
            press(next(n for n in offered if n["text"] == "716"))
        else:
            choose()
    tap_until_gone("com.android.permissioncontroller:id/permission_allow_button", 15, optional=True)
    check(wait_for("ride", mark, 20) is not None, "the ride begins")
    vehicle.held = False
    check(wait_for("service", mark, 20) is not None, "the ride service runs")


def choose() -> None:
    """The way for riders who know better."""
    say("Choosing the line by hand")
    # The card may change under the finger while the app is still finding out. Then one taps again.
    for _ in range(5):
        if tap("Choose a line", 10, optional=True) and find("Line number", 12):
            break
    # An emulator without a graphics card may take ten seconds to get through three keys, or lose one.
    typed = lambda n: n.get("text") == "716" and n.get("class") == "android.widget.EditText"
    tile = lambda n: n.get("text") == "716" and n.get("class") != "android.widget.EditText"
    for _ in range(3):
        tap("Line number", 20)
        adb("shell", "input", "text", "716")
        if until(typed):
            break
        adb("shell", "input", "keyevent", "KEYCODE_MOVE_END", *["KEYCODE_DEL"] * 6)
    if not check(until(typed, 5) is not None, "716 is typed"):
        finish()
    adb("shell", "input", "keyevent", "KEYCODE_BACK")  # the keyboard
    # Typed in, 716 leaves its own tile and no other.
    until(lambda n: re.fullmatch(r"\d{1,3}", n.get("text", "")) and n["text"] != "716", gone=True)
    found = until(tile)
    if not check(found is not None, "716 is in the list"):
        screenshot("missing-716")
        finish()
    press(found)
    check(find(RIDE_NOW, 30) is not None, "its directions are shown")
    time.sleep(1)
    screenshot("3-directions")
    for _ in range(5):
        screen = nodes()
        for card in [n for n in screen if "Piast" in n.get("text", "")]:
            button = next((n for n in screen if n.get("text") == RIDE_NOW and top(n) > top(card)), None)
            if button:
                press(button)
                return
        time.sleep(1)
    check(False, "the direction to Piastow can be picked")
    finish()


def until(fits, timeout: float = 40, gone: bool = False) -> dict | None:
    """The last element that fits, or with [gone] nothing as soon as none does."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        screen = nodes()
        hits = [n for n in screen if fits(n)]
        if hits and not gone:
            return hits[-1]
        if screen and not hits and gone:
            return None
        time.sleep(0.5)
    return None


def look_at_a_stop(mark: int) -> None:
    """From the list of the route to the map, and back to the same row of the list."""
    middle = lambda n: sum(map(int, re.findall(r"\d+", n["bounds"])[1::2])) / 2
    left = lambda n: int(re.findall(r"\d+", n["bounds"])[0])
    stop = when = None
    for _ in range(6):
        adb("shell", "input", "swipe", "540", "1700", "540", "1000", "600")
        time.sleep(2)
        screen = nodes()
        head = next((top(n) for n in screen if n.get("content-desc") == "Show less"), None)
        if head is None:
            continue
        # Only stops have nothing but a time at the end of their row. The bar over the map has some too.
        for n in [n for n in screen if re.fullmatch(r"<?\d+ min", n.get("text", "")) and head + 200 < top(n) < 1900]:
            name = next((m for m in screen if m.get("text") and left(m) < left(n) and abs(middle(m) - middle(n)) < 12), None)
            if name:
                stop, when = name["text"], n
                break
        if when:
            break
    if not check(when is not None, "the list of the route has stops with their times"):
        return
    press(when)
    check(find(r"(Stop|Last stop)\s+·\s+in .+", 15) is not None, f"a tap on {stop} opens its card")
    check(find("A short walk away|Lines from here", 5) is not None, "it says what is around it or what stops there")
    time.sleep(3)
    screenshot("5-stop")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    check(find("Show less", 15) is not None and find(re.escape(stop), 5) is not None, f"one step back is the list, with {stop} still in sight")
    check(not any(e["event"] == "end" for e in events[mark:]), "the ride goes on")


def ride(vehicle: Vehicle) -> None:
    mark = next(i for i, e in enumerate(events) if e["event"] == "ride")
    call = {"what": "the call", "from": 0.0, "to": 0.0, "mark": 0}
    button = {"what": "the pause button", "from": 0.0, "to": 0.0, "mark": 0}
    locked = look = 0.0
    awake: list[bool] = []

    def hold(it: dict, begins: list[str], ends: list[str]) -> None:
        """Interrupt the middle of a story and let it go on after HOLD_SEC."""
        now = time.time()
        last = next((e for e in reversed(events) if e["event"] in ("tell", "told")), None)
        if not it["from"]:
            if last and last["event"] == "tell" and 5 < now - last["at"] < 12:
                it.update({"from": now, "mark": len(events)})
                vehicle.held = True  # so that the place is still there afterwards
                adb(*begins)
                say(f"{it['what']} begins")
        elif not it["to"] and now - it["from"] > HOLD_SEC:
            adb(*ends)
            it["to"] = time.time()
            vehicle.held = False
            say(f"{it['what']} ends")
            screen_off()  # a call wakes the phone up

    told_on_screen = False
    deadline = time.time() + 45 * 60
    while time.time() < deadline and not any(e["event"] == "end" for e in events[mark:]):
        stop_if_crashed()
        # Only a story that has just begun is still there when the slow emulator has done all this.
        if not told_on_screen and events[-1]["event"] == "tell" and time.time() - events[-1]["at"] < 4:
            time.sleep(3)
            screenshot("4-story")
            # On hold for a moment: otherwise the story may be over before the slow emulator has pulled
            # the sheet up and read the screen.
            story = next(e["detail"].split()[0] for e in reversed(events) if e["event"] == "tell")
            vehicle.held = True
            adb("shell", "cmd", "media_session", "dispatch", "pause")
            for pull in range(1, 4):
                adb("shell", "input", "swipe", "540", "1760", "540", "500", "300")
                time.sleep(2)
                if find("Show less", 8):
                    break
            check(find("Show less", 5) is not None, f"the sheet pulls up ({pull} of 3 pulls)")
            check(shows(text_of(story)), f"it shows the text of {story}")
            screenshot("5-text")
            look_at_a_stop(mark)
            adb("shell", "cmd", "media_session", "dispatch", "play")
            vehicle.held = False
            adb("shell", "input", "swipe", "540", "440", "540", "2200", "250")
            time.sleep(2)
            screenshot("6-map")
            told_on_screen = True
        elif told_on_screen and not locked:
            adb("shell", "dumpsys", "battery", "unplug")
            screen_off()
            check("mWakefulness=Awake" not in adb("shell", "dumpsys", "power"), "the screen is off")
            adb("shell", "dumpsys", "deviceidle", "force-idle", "light")
            locked = time.time()
        elif locked:
            if time.time() > look:
                awake.append(holds_wake_lock())
                look = time.time() + 5
            hold(call, ["emu", "gsm", "call", "5551234"], ["emu", "gsm", "cancel", "5551234"])
            if call["to"] and time.time() - call["to"] > 60:
                press = ["shell", "cmd", "media_session", "dispatch"]
                hold(button, [*press, "pause"], [*press, "play"])
            if button["to"] and "card" not in button and events[-1]["event"] == "tell" and time.time() - events[-1]["at"] > 4:
                button["card"] = 1
                adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
                time.sleep(2)
                screenshot("7-locked")
                screen_off()
        time.sleep(1)

    seen = events[mark:]
    tells = [(e, e["detail"].split()[0]) for e in seen if e["event"] == "tell"]
    told = [e["detail"] for e in seen if e["event"] == "told"]
    # About twelve are planned, and each interruption costs the one or two it holds up.
    check(len(tells) >= 6, f"{len(tells)} stories were told")
    check(len(set(s for _, s in tells)) == len(tells), "none of them twice")
    speaking = None
    for e in seen:
        if e["event"] == "tell":
            check(speaking is None, f"{e['detail'].split()[0]} does not cut into another story") if speaking else None
            speaking = e["detail"].split()[0]
        elif e["event"] in ("told", "dropped"):
            speaking = None
    for e, story in tells:
        at = vehicle.then(e["at"])
        away, late = metres(place(story), vehicle.at(at)), vehicle.past(place(story), at)
        # A few metres go by before the app knows where it is. A story about a street has all of it.
        if away > 700 or late > (450 if "along" in record(story) else 150):
            check(False, f"{story} was told {away:.0f} m from its place, {late:.0f} m past it")
    late = sorted(vehicle.past(place(s), vehicle.then(e["at"])) for e, s in tells)
    say(f"they began from {-late[0]:.0f} m before to {late[-1]:.0f} m after their places")
    check(len(told) >= len(tells) - 1, f"{len(told)} of them to the end")
    check(not any("error" in e["event"] for e in events), "no errors")
    for it in (call, button):
        if not check(bool(it["to"]), f"there was a story to interrupt with {it['what']}"):
            continue
        during = [e["event"] for e in events[it["mark"]:] if e["at"] < it["to"] - 1]
        after = [e["event"] for e in events[it["mark"]:] if e["at"] >= it["to"] - 1]
        check("held" in during, f"{it['what']} puts the story on hold")
        check("tell" not in during, f"no new story starts during {it['what']}")
        check("goes-on" in after, f"the story goes on after {it['what']}")
        begun = next(e for e in reversed(events[: it["mark"]]) if e["event"] == "tell")
        ended = next((e for e in events[it["mark"]:] if e["event"] in ("dropped", "told")), {"at": 0.0, "event": "nothing"})
        story = begun["detail"].split()[0]
        heard, whole = it["from"] - begun["at"] + ended["at"] - it["to"], record(story, "voice.json")["en"]["seconds"]
        check(ended["event"] == "told" and heard > 0.8 * whole, f"{story} is told to its end: {heard:.0f} of {whole:.0f} s")
    dark = [e for e, _ in tells if e["at"] > locked]
    check(len(dark) >= 4, f"{len(dark)} stories with the screen off")
    # Between two positions the processor may sleep, unless a story is about to begin.
    kept = sum(awake) / max(1, len(awake))
    check(0 < kept < 0.75, f"in the pocket the ride kept the phone awake for {kept:.0%} of the time")
    late = sum(e["event"] == "late" for e in seen)
    check(late <= 2, f"positions stayed away {late} time(s)")
    end = next((e for e in seen if e["event"] == "end"), None)
    check(end is not None and end["detail"] == "TERMINUS", f"the ride ends by itself at the terminus ({end and end['detail']}, {vehicle.along:.0f} of {vehicle.length:.0f} m)")
    time.sleep(3)
    check(not holds_wake_lock(), "the wake lock is released")
    check("isForeground=true" not in adb("shell", "dumpsys", "activity", "services", PACKAGE), "the service has stopped")
    adb("shell", "dumpsys", "deviceidle", "unforce")
    adb("shell", "dumpsys", "battery", "reset")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    time.sleep(4)
    screenshot("8-ended")


def look_around() -> None:
    """The way back, from the list of lines, as a trial without a bus."""
    tap("Done")
    time.sleep(3)
    mark = len(events)
    if tap("Choose a line", 20):
        time.sleep(3)
        screenshot("9-lines")
        tap("13")
        time.sleep(2)
        screenshot("10-directions")
        tap("Try it out")
        check(wait_for("tell", mark, 40) is not None, "a trial ride tells the first story")
        time.sleep(6)
        screenshot("11-tram")


def stop_if_crashed() -> None:
    """Later steps only time out once the app is gone, so say why at once."""
    if crashed():
        screenshot("crash")
        finish()


def offline() -> bool:
    """Without the city's live data: there is no such bus on the street today. Just after it has
    started, a phone may ignore this or connect once more, so it has to stay away for a while.
    (Not in airplane mode: a call has to come in later.)"""
    quiet = 0
    for _ in range(40):
        adb("shell", "svc", "wifi", "disable")
        adb("shell", "svc", "data", "disable")
        time.sleep(2)
        quiet = quiet + 1 if "Active default network: none" in adb("shell", "dumpsys", "connectivity", timeout=40) else 0
        if quiet == 5:
            return True
    return False


def main() -> None:
    adb("install", "-r", str(apk), timeout=240, check=True)
    adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
    # An emulator's own launcher may hang and cover the app. Our crashes are read from the log.
    # One that hung before this line still shows: nodes() closes it.
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    check(offline(), "the network is off")
    if due:
        adb("root")
        adb("wait-for-device")
        adb("shell", "settings", "put", "global", "auto_time", "0")
        # Well before, so that the clock only ever goes forwards while the app runs.
        set_clock(due - 1200)
    threading.Thread(target=follow_log, daemon=True).start()
    vehicle = Vehicle()
    time.sleep(1)
    adb("shell", "monkey", "-p", PACKAGE, "-c", "android.intent.category.LAUNCHER", "1")
    arrive()
    begin(vehicle)
    ride(vehicle)
    look_around()
    finish()


def finish() -> None:
    crash = crashed()
    check(crash is None, "no crash" + (f": {crash}" if crash else ""))
    (out / "events.json").write_text(json.dumps(events, indent=1))
    say(f"{len(failures)} failure(s)")
    for failure in failures:
        say(f"  {failure}")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
