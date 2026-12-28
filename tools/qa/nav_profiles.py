#!/usr/bin/env python3
"""Pocket Nuts device test, one command: D-pad navigation and game profiles. Prepares, runs, puts back, ends alone.

Usage:
  nav_profiles.py <adb-serial> <debug.apk> (--holds LIST --as NAME | --no-holds) [--game PKG] [--only nav,profiles] [--out DIR]
  nav_profiles.py --self-test

  debug.apk   a debug build (package com.brumeh.pocketnuts.debug); it runs beside the release app, which is never opened
  --game      the app that plays the game (default: the first of a few light system apps found with a launcher entry)
  --holds     a shared markdown list of who holds each device; the run starts only when NAME holds this one
  --cases     base (what the current release does and every build must keep), next (targets the current release does not meet yet, tagged [next: ...]); both by default

Checks, all by data: the focused control and its text from a screen dump, the active profile from the build's own
/live row, and the md5 of the release app's settings files (root only).
  nav       every section opens from the rail; Left lands on the open section; Right comes back to the same control;
            B from a page opened by a Performance row comes back to that row
  profiles  the game's profile within 6 s of it coming to the front; back from Settings within 6 s, 5 of 5 (next: 4 s);
            the share sheet over the game for 5 s never drops it; the home screen drops it
A failed check runs once more by itself: a different result the second time is reported as UNSTABLE.

Needs: adb, python 3.8+, a landscape handheld awake and unlocked, with root (xsu or su) or Shizuku running.
Changes, all put back at the end: the debug build (installed, then removed), Settings and the game app opened and
closed, the home screen in front. Settings and packages are compared before and after; a difference is a failure.
Out: summary on stdout (20 lines at most), the full log, screen dumps and screenshots of failures in --out.
Exit code: 0 all passed, 1 a failure, 2 nothing failed but something did not run, or the run refused to start.
"""
import argparse
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PKG = "com.brumeh.pocketnuts.debug"
RELEASE = "com.brumeh.pocketnuts"
ACTIVITY = f"{PKG}/com.brumeh.pocketnuts.MainActivity"
REPO = Path(__file__).resolve().parents[2]
GAMES = ["com.android.documentsui", "com.android.calculator2", "com.google.android.calculator", "com.android.gallery3d",
         "com.android.deskclock", "com.google.android.deskclock", "ru.elron.gamepadtester"]
SECTIONS = ["nav_home", "tool_debloat", "nav_optimize", "tool_performance", "nav_battery", "nav_device"]
RAIL_MAX_X = 0.06  # rail items start a few px from the left edge (x 18 of 1240 on the DMG); page controls start past the 64 dp rail
SERIAL = ""
LOG = None


class LinkLost(Exception):
    """adb stopped answering."""


class Refused(Exception):
    """The run can't start, or must stop, without risk to the device."""


class NotRun(Exception):
    """This check can't be made here; the reason is the message."""


def log(text):
    LOG.write(f"[{time.strftime('%H:%M:%S')}] {text}\n")
    LOG.flush()


def adb(*args, timeout=60):
    try:
        r = subprocess.run(["adb", "-s", SERIAL, *args], capture_output=True, timeout=timeout, stdin=subprocess.DEVNULL)
    except subprocess.TimeoutExpired:
        raise LinkLost(f"no answer in {timeout} s: adb {args[0]}")
    if r.returncode and re.search(rb"^(adb|error): .*(device|closed|connect|protocol)", r.stderr, re.M):
        raise LinkLost("device gone")
    return r


def sh(cmd, timeout=60):
    # stderr dropped: AYANEO's property hook prints a harmless NumberFormatException in every app_process command
    return adb("shell", cmd + " 2>/dev/null", timeout=timeout).stdout.decode("utf8", "replace").replace("\r", "").strip()


def key(*names, wait=0.6):
    sh("input keyevent " + " ".join(names))
    time.sleep(wait)


# --- parsers ------------------------------------------------------------------------------------------------------------
class Node:
    def __init__(self, e):
        self.text = e.get("text") or e.get("content-desc") or ""
        self.focused = e.get("focused") == "true"
        self.box = tuple(int(v) for v in re.findall(r"-?\d+", e.get("bounds", "0,0,0,0")))

    def holds(self, o):
        a, b = self.box, o.box
        return b[0] >= a[0] and b[1] >= a[1] and b[2] <= a[2] and b[3] <= a[3]

    def area(self):
        return (self.box[2] - self.box[0]) * (self.box[3] - self.box[1])


def parse(xml):
    xml = xml[xml.find("<?xml"):xml.rfind("</hierarchy>") + len("</hierarchy>")]
    return [Node(e) for e in ET.fromstring(xml).iter("node")]


def focus(nodes):
    # A focused node half the page or more is the window with nothing focused in it, not a control.
    f = [n for n in nodes if n.focused and n.area() < nodes[0].area() / 2] if nodes else []
    return f[-1] if f else None


def names(nodes, f):
    return [n.text for n in nodes if n.text and f.holds(n)] if f else []


def field(row, name):
    """One column of a `content query` row; the json columns hold commas, these never do."""
    m = re.search(r"(?:^|, |Row: \d+ )%s=([^,]*)" % name, row)
    return None if not m else "" if m.group(1) == "NULL" else m.group(1)


def strings(lang):
    folder = {"pt": "values-pt", "es": "values-es"}.get(lang, "values")
    out = {}
    for d in ("values", folder):
        for e in ET.parse(REPO / "app/src/main/res" / d / "strings.xml").getroot().iter("string"):
            out[e.get("name")] = re.sub(r"\\(['\"@?])", r"\1", "".join(e.itertext())).strip('"')
    return out


def tdp_prefs(game):
    """The debug build's settings: a profile for [game] with the overlay on, so the service runs without clock control."""
    json = '{"games":{"%s":{"overlay":"MINI"}}}' % game
    return ("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n"
            '    <string name="settings">' + json.replace('"', "&quot;") + "</string>\n</map>\n")


# --- results ------------------------------------------------------------------------------------------------------------
results = {"PASS": 0, "FAIL": 0, "UNSTABLE": 0, "NOT RUN": 0}
lines = []
OUT = Path("qa-out")


def report(kind, text):
    results[kind] += 1
    lines.append(f"{kind}: {text}")
    log(f"{kind}: {text}")


CASES = {"base", "next"}


def case(name, fn, target=None):
    """Runs [fn] (returns (ok, detail)); a failure runs once more by itself, and a changed result is UNSTABLE.

    [target]: one the current release does not meet yet; run with --cases next."""
    if ("next" if target else "base") not in CASES:
        return
    name = f"[{target}] {name}" if target else name
    first = second = None
    try:
        first = fn()
        if not first[0]:
            snap(name)
            log(f"{name}: failed once ({first[1]}), running again")
            second = fn()
    except NotRun as e:
        return report("NOT RUN", f"{name}: {e}")
    if first[0]:
        report("PASS", name)
    elif second[0]:
        report("UNSTABLE", f"{name}: failed ({first[1]}), then passed")
    else:
        snap(name + "-again")
        report("FAIL", f"{name}: {second[1]}")


def snap(name):
    if not SERIAL:
        return
    tag = re.sub(r"\W+", "-", name)[:40]
    (OUT / f"{tag}.png").write_bytes(adb("exec-out", "screencap -p").stdout)
    (OUT / f"{tag}.xml").write_bytes(adb("exec-out", "uiautomator dump /dev/tty").stdout)


# --- the device ---------------------------------------------------------------------------------------------------------
def held(table, who):
    rows = [l for l in Path(table).read_text(encoding="utf8").splitlines() if l.startswith("|") and SERIAL in l]
    if len(rows) != 1:
        raise Refused(f"this serial is in {len(rows)} rows of the device list")
    # only the last column holds the hold: notes elsewhere can be bold too ("**no PIN since ...**")
    holders = re.findall(r"\*\*(?:HELD: )?([^*|]*?) since \d{4}-[^*|]*\*\*", rows[0].rstrip().rstrip("|").rsplit("|", 1)[-1])
    if not holders or any(not re.match(re.escape(who) + r"(?![\w/-])", h) for h in holders):
        raise Refused(f"the device list does not show this device held by {who} alone")


def usable():
    if adb("get-state").stdout.strip() != b"device":
        raise Refused("the device is not connected")
    if "mWakefulness=Awake" not in sh("dumpsys power | grep mWakefulness="):
        raise Refused("the screen is off: wake and unlock the device first")
    if "isKeyguardShowing=true" in sh("dumpsys window | grep isKeyguardShowing"):
        raise Refused("the device is locked: unlock it first")


def state():
    """What a run must leave as it found: packages and their enabled state, every setting that is not a counter."""
    noise = re.compile(r"(^|_)(time|timestamp|count|last|uptime|millis)(_|$)|_ts$|boot_count|usage|netstats|wifi_scan|"
                       r"next_alarm|heartbeat|screen_brightness_float|adaptive", re.I)
    out = {"packages": sh("pm list packages -u -e"), "disabled": sh("pm list packages -d")}
    for ns in ("system", "secure", "global"):
        out[ns] = "\n".join(l for l in sh(f"settings list {ns}").splitlines() if not noise.search(l.split("=")[0]))
    return out


class Device:
    def __init__(self, game):
        self.root = next((p for p in ("xsu -c", "su -c") if sh(f"{p} id").startswith("uid=0")), None)
        self.game = game or next((g for g in GAMES if "/" in sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {g} | tail -1")), None)
        if not self.game:
            raise Refused("no app to play the game: give one with --game")
        lang = sh("getprop persist.sys.locale") or sh("getprop ro.product.locale")
        self.tr = strings(lang[:2])

    def ui(self):
        for _ in range(5):
            raw = adb("exec-out", "uiautomator dump /dev/tty").stdout.decode("utf8", "replace")
            if "</hierarchy>" in raw:
                return parse(raw)
            time.sleep(1)
        raise NotRun("the screen could not be read")

    def live(self):
        cmd = f"content query --uri content://{PKG}.hinge/live"
        row = sh(f"{self.root} '{cmd}'" if self.root else f"run-as {PKG} {cmd}")
        if "Row:" not in row:
            raise NotRun("the build's /live row could not be read: " + row[:80])
        return row

    def profile(self):
        return field(self.live(), "profile")

    def label(self):
        """The game's name in Performance, from the build's own /profiles rows."""
        cmd = f"content query --uri content://{PKG}.hinge/profiles"
        rows = sh(f"{self.root} '{cmd}'" if self.root else f"run-as {PKG} {cmd}")
        row = next((r for r in rows.splitlines() if field(r, "key") == self.game), None)
        if not row:
            raise NotRun("the game's profile is not in the build's /profiles rows")
        return field(row, "label")

    def front(self, pkg):
        sh(f"monkey -p {pkg} -c android.intent.category.LAUNCHER 1 >/dev/null")

    def release_prefs(self):
        return sh(f"{self.root} 'md5sum /data/data/{RELEASE}/shared_prefs/*'") if self.root else None

    # --- before and after ---
    def prepare(self, apk):
        usable()
        if f"package:{PKG}" in sh("pm list packages").split():
            raise Refused(f"{PKG} is already installed: remove it first, its data would be lost")
        self.before = state()
        self.prefs = self.release_prefs()
        r = adb("install", "-r", "-g", str(apk), timeout=300)
        if b"Success" not in r.stdout:
            raise Refused("install failed: " + r.stdout.decode("utf8", "replace").strip()[-160:])
        sh(f"am force-stop {PKG}")
        ui = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <boolean name=\"onboarded\" value=\"true\" />\n</map>\n"
        for name, text in (("ui", ui), ("tdp", tdp_prefs(self.game))):
            p = subprocess.run(["adb", "-s", SERIAL, "shell", f"run-as {PKG} sh -c 'mkdir -p shared_prefs && cat > shared_prefs/{name}.xml'"],
                               input=text.encode(), capture_output=True, timeout=30)
            if adb("shell", f"run-as {PKG} cat shared_prefs/{name}.xml").stdout.replace(b"\r", b"") != text.encode() or p.returncode:
                raise Refused(f"could not write the debug build's {name} settings")
        sh(f"pm grant {PKG} moe.shizuku.manager.permission.API_V23; appops set {PKG} SYSTEM_ALERT_WINDOW allow")
        self.open()
        log(f"game {self.game}, root {'yes' if self.root else 'no'}, lang {self.tr['nav_home']}")

    def put_back(self):
        sh(f"am force-stop {self.game}; am force-stop com.android.settings; am force-stop {PKG}; pm uninstall {PKG}; input keyevent HOME")
        time.sleep(3)
        now = state()
        diff = [k for k in self.before if self.before[k] != now[k]]
        for k in diff:
            was, got = set(self.before[k].splitlines()), set(now[k].splitlines())
            log(f"changed {k}: gone {sorted(was - got)[:5]} new {sorted(got - was)[:5]}")
        report("FAIL" if diff else "PASS", "device as found (packages, settings)" + (f": {', '.join(diff)} differ, see the log" if diff else ""))
        if self.prefs is not None:
            same = self.release_prefs() == self.prefs
            report("PASS" if same else "FAIL", "release app's settings files, md5 as before" if same else "release app's settings files changed")

    # --- moving around the app ---
    def open(self):
        sh(f"am force-stop {PKG}; am start -W -n {ACTIVITY} >/dev/null")
        time.sleep(3)

    def settled(self):
        last = None
        for _ in range(8):
            nodes = self.ui()
            now = [(n.text, n.box, n.focused) for n in nodes]
            if now == last:
                return nodes
            last = now
            time.sleep(0.6)
        return nodes

    def in_rail(self, nodes, f):
        """The section name the focus is on, when it is on the rail."""
        rail = [self.tr[s] for s in SECTIONS]
        if not f or f.box[0] > nodes[0].box[2] * RAIL_MAX_X:
            return None
        return next((t for t in names(nodes, f) if t in rail), None)

    def to_rail(self):
        for _ in range(6):
            nodes = self.settled()
            here = self.in_rail(nodes, focus(nodes))
            if here:
                return here
            key("DPAD_LEFT")
        raise NotRun("the rail could not be reached with the D-pad")

    def open_section(self, s):
        """From the rail, A on section [s]; returns the page's focused control (text, box)."""
        rail = [self.tr[x] for x in SECTIONS]
        for _ in range(10):
            here = self.to_rail()
            gap = SECTIONS.index(s) - rail.index(here)
            if gap == 0:
                key("BUTTON_A", wait=2)
                nodes = self.settled()
                f = focus(nodes)
                return (tuple(names(nodes, f)), f.box) if f and not self.in_rail(nodes, f) else None
            key(*["DPAD_DOWN" if gap > 0 else "DPAD_UP"] * abs(gap))
        raise NotRun(f"{self.tr[s]} could not be picked in the rail")

    def page_focus(self):
        nodes = self.settled()
        f = focus(nodes)
        return (tuple(names(nodes, f)), f.box) if f else None


# --- the checks ---------------------------------------------------------------------------------------------------------
def nav_cases(dev):
    for s in SECTIONS:
        title = dev.tr[s]

        def opens(s=s):
            dev.open()
            got = dev.open_section(s)
            if not got:
                return False, "no control of the page focused after A"
            back = dev.to_rail()
            return back == dev.tr[s], f"Left went to {back}"
        case(f"{title}: opens from the rail, Left lands on it", opens)

        def returns(s=s):
            dev.open()
            if not dev.open_section(s):
                return False, "no control of the page focused after A"
            key("DPAD_DOWN", "DPAD_DOWN")
            was = dev.page_focus()
            if not was:
                raise NotRun("nothing focused after two Down presses")
            dev.to_rail()
            key("DPAD_RIGHT", wait=1.5)
            now = dev.page_focus()
            return same_spot(now, was), f"was on {was[0][:1]}, came back to {now[0][:1] if now else 'nothing'}"
        case(f"{title}: Left then Right comes back to the same control", returns, "next: focus kept")

    def row_back():
        dev.open()
        if not dev.open_section("tool_performance"):
            return False, "Performance: nothing focused"
        label = dev.label()
        for way in ["DPAD_DOWN"] * 14 + ["DPAD_UP"] * 28:
            nodes = dev.settled()
            f = focus(nodes)
            got = names(nodes, f)
            if label in got:
                break
            key(way)
        else:
            raise NotRun(f"the game's row ({label}) was not reached in Performance")
        was = (tuple(got), f.box)
        key("BUTTON_A", wait=2)
        if dev.page_focus() == was:
            raise NotRun("A on the game's row opened nothing")
        key("BUTTON_B", wait=2)
        now = dev.page_focus()
        return same_spot(now, was), f"came back to {now[0][:1] if now else 'nothing'}"
    case("Performance: B from a game's page comes back to its row", row_back, "next: row kept")


def same_spot(a, b):
    """The same control at the same place, up to 4 px: a page can come back scrolled by a pixel."""
    return bool(a and b) and a[0] == b[0] and all(abs(x - y) <= 4 for x, y in zip(a[1], b[1]))


def wait_profile(dev, want, most=3.0):
    """Seconds until the active profile is [want], or None after [most] s."""
    t = time.time()
    while time.time() - t <= most:
        if dev.profile() == want:
            return round(time.time() - t, 1)
        time.sleep(0.25)
    return None


def profile_cases(dev):
    g = dev.game

    def first():
        sh("input keyevent HOME")
        time.sleep(3)
        dev.front(g)
        took = wait_profile(dev, g, 6)
        return took is not None, f"not in 6 s (profile '{dev.profile()}')"
    case("game's profile within 6 s of the game in front", first)

    def from_settings():
        times = []
        for _ in range(5):
            dev.front(g)
            if wait_profile(dev, g, 6) is None:
                raise NotRun("the game's profile never came in the first place")
            sh("am start -a android.settings.SETTINGS >/dev/null")
            time.sleep(4)
            dev.front(g)
            times.append(wait_profile(dev, g, 6))
        seen.append(times)
        ok = sum(1 for t in times if t is not None)
        return ok == 5, f"{ok} of 5 within 6 s, times {times}"
    seen = []
    case("back from Settings: game's profile within 6 s, 5 of 5", from_settings)

    def within_4():
        # The app looks every 2 s and one read of the profile takes about 1.3 s: a time under that sum cannot be told apart.
        if not seen:
            raise NotRun("the 6 s case did not run")
        times = seen[-1]
        ok = sum(1 for t in times if t is not None and t <= 4)
        return ok == 5, f"{ok} of 5 within 4 s, times {times}"
    case("back from Settings: game's profile within 4 s, 5 of 5 (same five returns)", within_4, "next: 4 s")

    def share_sheet():
        dev.front(g)
        if wait_profile(dev, g, 6) is None:
            raise NotRun("the game's profile never came in the first place")
        sh("am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT test >/dev/null")
        seen, t = [], time.time()
        while time.time() - t < 5:
            seen.append(dev.profile())
            time.sleep(0.4)
        key("BACK")
        lost = [p for p in seen if p != g]
        return not lost, f"left the game's profile in {len(lost)} of {len(seen)} reads"
    case("share sheet over the game for 5 s: profile kept", share_sheet)

    def home():
        dev.front(g)
        wait_profile(dev, g, 6)
        sh("input keyevent HOME")
        took = wait_profile(dev, "", 6)
        return took is not None, "game's profile still on 6 s after Home"
    case("home screen in front: game's profile off", home)


# --- self-test ----------------------------------------------------------------------------------------------------------
def self_test():
    row = "Row: 0 api=1, game=com.x.y, profile=com.x.y, cpu_mhz_json={\"0\":1800,\"4\":2400}, limit="
    assert field(row, "profile") == "com.x.y" and field(row, "game") == "com.x.y" and field(row, "limit") == ""
    assert field("Row: 0 profile=NULL, game=a", "profile") == "" and field("Row: 0 x=1", "profile") is None
    xml = ('junk<?xml version="1.0"?><hierarchy><node bounds="[0,0][100,100]" focused="true"/><node bounds="[0,10][20,20]" focused="true">'
           '<node text="Debloat" bounds="[1,11][19,19]"/></node><node text="Home" bounds="[0,0][20,9]"/></hierarchy>more')
    n = parse(xml)
    assert same_spot((["A"], (0, 0, 9, 9)), (["A"], (0, 1, 9, 10))) and not same_spot((["A"], (0, 0, 9, 9)), (["A"], (0, 40, 9, 49)))
    assert not same_spot((["A"], (0, 0, 9, 9)), (["B"], (0, 0, 9, 9))) and not same_spot(None, None)
    assert names(n, focus(n)) == ["Debloat"] and focus(n[:1]) is None
    p = tdp_prefs("a.b")
    assert "&quot;a.b&quot;:{&quot;overlay&quot;:&quot;MINI&quot;}" in p and '"' not in p.split("<string")[1].split(">")[1].split("<")[0]
    for lang in ("en", "pt", "es"):
        t = strings(lang)
        assert all(t.get(s) for s in SECTIONS + ["tdp_default"])
    d = Device.__new__(Device)
    d.tr = strings("en")
    assert d.in_rail(n, focus(n)) == "Debloat"
    calls = iter([(False, "x"), (True, "")])
    case("unstable", lambda: next(calls))
    assert results["UNSTABLE"] == 1
    print("self-test ok")


def main():
    global SERIAL, OUT, LOG
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("serial", nargs="?")
    p.add_argument("apk", nargs="?")
    p.add_argument("--holds")
    p.add_argument("--as", dest="who")
    p.add_argument("--no-holds", action="store_true")
    p.add_argument("--game")
    p.add_argument("--only", default="nav,profiles", type=lambda s: s.split(","))
    p.add_argument("--cases", default="base,next", type=lambda s: set(s.split(",")))
    p.add_argument("--out", default="qa-out")
    p.add_argument("--self-test", action="store_true")
    a = p.parse_args()
    OUT = Path(a.out)
    OUT.mkdir(parents=True, exist_ok=True)
    LOG = open(OUT / "log.txt", "a", encoding="utf8")
    if a.self_test:
        return self_test()
    if not (a.serial and a.apk):
        p.error("give the device's adb serial and the debug APK")
    SERIAL = a.serial
    CASES.clear()
    CASES.update(a.cases)
    started, dev = time.time(), None
    try:
        if a.holds and a.who:
            held(a.holds, a.who)
        elif not a.no_holds:
            raise Refused("give --holds LIST --as NAME, or --no-holds for a device nobody else uses")
        model, version = sh("getprop ro.product.model"), sh("getprop ro.build.version.release")
        print(f"== Pocket Nuts navigation and profiles: {Path(a.apk).name} on {model}, Android {version}")
        dev = Device(a.game)
        dev.prepare(a.apk)
        if "nav" in a.only:
            nav_cases(dev)
        if "profiles" in a.only:
            profile_cases(dev)
    except (Refused, LinkLost) as e:
        report("NOT RUN", f"stopped: {e}")
    finally:
        if dev and hasattr(dev, "before"):
            try:
                dev.put_back()
            except (LinkLost, NotRun) as e:
                report("NOT RUN", f"put back: {e}; remove {PKG} by hand")
    shown = [l for l in lines if not l.startswith("PASS")][:15]
    print("\n".join(shown) if shown else "all checks passed")
    print("== {PASS} passed, {FAIL} failed, {UNSTABLE} unstable, {NOT RUN} not run".format(**results)
          + f", {int(time.time() - started)} s; log in {OUT / 'log.txt'}")
    sys.exit(1 if results["FAIL"] or results["UNSTABLE"] else 2 if results["NOT RUN"] else 0)


if __name__ == "__main__":
    main()
