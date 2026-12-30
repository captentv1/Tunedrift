"""Emulator test of the native Android app (Kotlin, Jetpack Compose, Media3): only the essential checks, kept short.
Update over the last release without uninstalling, the app opens, the music plays and goes on in the background,
Android Auto sees the app (tabs, lists, covers, buttons, search, voice), a real song downloads.
Installs the APK, puts one song per format on the device, opens the app, starts the music from the player
service (as a widget does), checks that Android's media session reports playback and that the position moves,
opens Now playing, the settings and the DJ mode, swipes the app away while it plays (the music must go on),
and fails on any crash of the app. Screenshots go to the output folder for a look by eye.
Usage: native_test.py <apk> <out_dir> <songs_dir>"""
import base64
import io
import re
import subprocess
import sys
import time
from pathlib import Path

APK, OUT, SONGS = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3])
OUT.mkdir(parents=True, exist_ok=True)
PACKAGE = "com.musicflow.play"
problems = []


def adb(*args, check=True, timeout=120):
    r = subprocess.run(["adb", *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
    if check and r.returncode:
        raise SystemExit(f"adb {' '.join(args)} failed: {r.stdout}{r.stderr}")
    return r.stdout


def shot(name):
    with open(OUT / f"{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)
    print("screenshot", name)


def alive():
    return adb("shell", "pidof", PACKAGE, check=False).strip() != ""


def crashes():
    log = adb("logcat", "-d", "-b", "crash", check=False)
    return [b for b in log.split("--------- beginning") if PACKAGE in b and ("FATAL" in b or "ANR" in b)]


def session():
    """(state, position ms) of the app's media session."""
    out = adb("shell", "dumpsys", "media_session", check=False)
    part = out[out.find(PACKAGE):] if PACKAGE in out else ""
    m = re.search(r"state=PlaybackState \{state=(\w+)\((\d+)\), position=(\d+)", part) or re.search(r"state=(\d+), position=(\d+)", part)
    if not m:
        return None, 0
    if len(m.groups()) == 3:
        return int(m.group(2)), int(m.group(3))
    return int(m.group(1)), int(m.group(2))


def why():
    """What the player, the sound and the services of Android say when the music stopped."""
    print("\n".join(adb("logcat", "-d", "-s", "TdWhy:*", "Tunedrift:*", "ExoPlayerImplInternal:*", "MediaCodecAudioRenderer:*",
                        "AudioTrack:W", "MediaFocusControl:*", "AudioSink:*", "AndroidRuntime:E", "MSessionService:*",
                        "MediaSessionService:*", "ActivityManager:W", "ForegroundServiceTypeLoggerModule:W", check=False).splitlines()[-150:]))
    print("WHY", adb("logcat", "-d", "-s", "TdWhy:*", check=False)[:12000])


def check(ok, what):
    print(("OK   " if ok else "FAIL ") + what)
    if not ok:
        problems.append(what)


import urllib.request

adb("wait-for-device")
adb("logcat", "-c", check=False)

# 1. Update over the last release: it must install without uninstalling (same key) and keep the app's data.
old = OUT / "previous.apk"
try:
    urllib.request.urlretrieve("https://github.com/captentv1/Tunedrift/releases/latest/download/Tunedrift.apk", old)
except Exception as e:
    print("no previous release:", e)
    old = None
if old:
    adb("install", "-g", str(old), timeout=300, check=False)
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity", check=False)
    time.sleep(6)
    first = re.search(r"firstInstallTime=(\S+ \S+)", adb("shell", "dumpsys", "package", PACKAGE, check=False))
out = subprocess.run(["adb", "install", "-r", "-g", APK], capture_output=True, text=True, timeout=300)
print(out.stdout, out.stderr)
check("Success" in out.stdout, "the new version installs over the previous one (no uninstall)")
if old and first:
    again = re.search(r"firstInstallTime=(\S+ \S+)", adb("shell", "dumpsys", "package", PACKAGE, check=False))
    check(again is not None and again.group(1) == first.group(1), "the update keeps the app and its data (same install)")
for p in ["android.permission.READ_EXTERNAL_STORAGE", "android.permission.POST_NOTIFICATIONS", "android.permission.READ_MEDIA_AUDIO"]:
    adb("shell", "pm", "grant", PACKAGE, p, check=False)

adb("shell", "mkdir", "-p", "/sdcard/Music/Tests")
for f in sorted(SONGS.iterdir()):
    adb("push", str(f), f"/sdcard/Music/Tests/{f.name}")
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file:///sdcard/Music/Tests/{f.name}", check=False)
# Android 11+ ignores that broadcast: the test songs were often not in Android's music list yet (the app then saw no
# song and nothing played). The whole storage is read again, and the test waits until the songs are listed.
adb("shell", "content", "call", "--method", "scan_volume", "--uri", "content://media", "--arg", "external_primary", check=False, timeout=180)
want = len(list(SONGS.iterdir()))
for _ in range(30):
    listed = adb("shell", "content", "query", "--uri", "content://media/external/audio/media", "--projection", "_data", check=False).count("/Music/Tests/")
    if listed >= want:
        break
    time.sleep(2)
print(f"songs listed by Android: {listed}/{want}")
time.sleep(2)

# 2. The app opens and finds the songs.
adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
time.sleep(8)
shot("01-home")
check(alive(), "the app opens")
adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)

# 3. The music plays (as the "Shuffle everything" widget button does) and the position moves.
adb("shell", "am", "start-foreground-service", "-n", f"{PACKAGE}/.PlaybackService",
    "-a", "com.musicflow.play.COMMAND", "--es", "command", "shuffleall", check=False)
time.sleep(6)
state, pos1 = session()
time.sleep(5)
state2, pos2 = session()
print("session", state, pos1, "→", state2, pos2)
check(state2 == 3 and pos2 > pos1, "the music plays and the position moves")
if not (state2 == 3 and pos2 > pos1):
    # Why it did not play: the app's and the player's lines, in the job's log.
    lines = adb("logcat", "-d", "-v", "brief", check=False).splitlines()
    keep = [l for l in lines if re.search(r"musicflow|Td[A-Z]|ExoPlayer|MediaSession|AndroidRuntime|ActivityManager.*(musicflow|ANR|Killing)", l)]
    print("\n".join(keep[-120:]))

# 4. Android Auto: the player service seen exactly as Auto sees it.
adb("logcat", "-c", check=False)
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "autotest", check=False)
auto = ""
for _ in range(60):
    time.sleep(3)
    auto = adb("logcat", "-d", "-s", "TdAuto:I", check=False)
    if "result=" in auto:
        break
print(auto)
check("result=ok" in auto, "Android Auto: tabs, lists, covers, buttons, search and voice work")

# 5. The music goes on with the app swiped away.
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "shuffleall", check=False)
for _ in range(20):
    time.sleep(1)
    if session()[0] == 3:
        break
time.sleep(2)
adb("shell", "input", "keyevent", "KEYCODE_HOME", check=False)
time.sleep(3)
adb("shell", "am", "kill", PACKAGE, check=False)
time.sleep(4)
s, p1 = session()
time.sleep(4)
s2, p2 = session()
print("background session", s, p1, "→", s2, p2)
if not (s2 == 3 and p2 > p1):
    why()
check(s2 == 3 and p2 > p1, "the music goes on in the background")

# TEMPORARY: the steps that fail now and then, many times, to find out why.
def command(c):
    adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", c, check=False)


for n in range(9):
    adb("logcat", "-c", check=False)
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", check=False)
    if n % 2 == 0:
        adb("shell", "am", "force-stop", PACKAGE, check=False)
        adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", check=False)
        time.sleep(6)
        command("autotest")
        for _ in range(30):
            time.sleep(2)
            if "result=" in adb("logcat", "-d", "-s", "TdAuto:I", check=False):
                break
    command("shuffleall")
    time.sleep(4)
    adb("shell", "input", "keyevent", "KEYCODE_HOME", check=False)
    time.sleep(2)
    adb("shell", "am", "kill", PACKAGE, check=False)
    time.sleep(3)
    a, pa = session()
    time.sleep(3)
    b, pb = session()
    good = b == 3 and pb > pa
    print("STRESS background", n, a, pa, b, pb, "good" if good else "BAD", flush=True)
    if not good:
        why()

# 6. A real song downloads (YouTube Music: outside our control, reported only).
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "pause", check=False)
adb("shell", "appops", "set", PACKAGE, "MANAGE_EXTERNAL_STORAGE", "allow", check=False)
adb("logcat", "-c", check=False)
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "dltest", check=False)
dl = ""
for _ in range(110):
    time.sleep(3)
    dl = adb("logcat", "-d", "-s", "TdDownload:I", check=False)
    if "result=" in dl:
        break
print(dl)
print(("OK   " if "result=done" in dl else "WARN ") + "a real song downloads from YouTube Music")

# 6b. A cut song (0:00 in Android) is repaired in the same file, a song whose file is gone leaves the list, and a song
# already on the phone is not downloaded twice.
def listed_songs():
    out = adb("shell", "content", "query", "--uri", "content://media/external/audio/media", "--projection", "_id:duration:_data", check=False)
    return {m[2].strip().rsplit("/", 1)[-1]: (m[0], int(m[1]) if m[1].isdigit() else 0) for m in re.findall(r"_id=(\d+), duration=(\w+), _data=(.*)", out)}


whole = next(SONGS.glob("*.opus")).read_bytes()
cut = OUT / "Cut song.opus"
cut.write_bytes(whole[:len(whole) * 6 // 10])
adb("push", str(cut), "/sdcard/Music/Tests/Cut song.opus")
adb("shell", "content", "call", "--method", "scan_volume", "--uri", "content://media", "--arg", "external_primary", check=False, timeout=180)
time.sleep(3)
adb("shell", "am", "force-stop", PACKAGE)
adb("shell", "su 0 rm '/data/media/0/Music/Tests/Fmt wav - Tester.wav'", check=False)
before = listed_songs()
print("before", before)
adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
for _ in range(15):
    time.sleep(3)
    after = listed_songs()
    if after.get("Cut song.opus", ("", 0))[1] and after.get("Fmt frag - Tester.m4a", ("", 0))[1] and "Fmt wav - Tester.wav" not in after:
        break
print("after", after)
check(after.get("Cut song.opus", ("", 0))[1] > 0, "a cut song is repaired (no more 0:00)")
check(after.get("Fmt frag - Tester.m4a", ("", 0))[1] > 0, "a badly built song is repaired once the access to the files is given")
check(after.get("Cut song.opus", ("a",))[0] == before.get("Cut song.opus", ("b",))[0], "the repaired song keeps its place in the playlists (same id)")
check("Fmt wav - Tester.wav" in before and "Fmt wav - Tester.wav" not in after, "a song whose file is gone leaves the list")

import http.server
import threading

SONG = next(SONGS.glob("*.mp3")).read_bytes()
# The same song at the size the app is told (see SelfTest.stream), given by pieces as YouTube does.
STREAM = SONG[:3_700_000].ljust(3_700_000, b"\0")


class OneSong(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/refused"):
            self.send_error(403)
            return
        if self.path.startswith("/stream"):
            a, b = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", "bytes=0-")).groups()
            a, b = int(a), int(b or len(STREAM) - 1)
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {a}-{b}/{len(STREAM)}")
            self.send_header("Content-Length", str(b - a + 1))
            self.end_headers()
            self.wfile.write(STREAM[a:b + 1])
            return
        self.send_response(200)
        self.send_header("Content-Length", str(len(SONG)))
        self.end_headers()
        self.wfile.write(SONG)


threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 8123), OneSong).serve_forever, daemon=True).start()
adb("logcat", "-c", check=False)
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "sametest", check=False)
same = ""
for _ in range(40):
    time.sleep(3)
    same = adb("logcat", "-d", "-s", "TdSame:I", check=False)
    if "result=" in same:
        break
print(same)
check("result=end" in same and "FAIL" not in same, "a song downloads, and is not downloaded twice")

# A song of the internet plays, then plays again from the cache although its address no longer answers.
adb("logcat", "-c", check=False)
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "streamtest", check=False)
stream = ""
for _ in range(80):
    time.sleep(3)
    stream = adb("logcat", "-d", "-s", "TdStream:I", check=False)
    if "result=" in stream:
        break
print(stream)
if "FAIL" in stream:
    why()
check(stream.count("OK ") == 2 and "FAIL" not in stream, "a song of the internet plays, and plays again from the cache")

for n in range(12):
    adb("shell", "am", "force-stop", PACKAGE, check=False)
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", check=False)
    time.sleep(6)
    if n % 3 != 2:
        adb("logcat", "-c", check=False)
        command("sametest")
        for _ in range(20):
            time.sleep(1.5)
            if "result=" in adb("logcat", "-d", "-s", "TdSame:I", check=False):
                break
    adb("logcat", "-c", check=False)
    command("streamlocal")
    out = ""
    for _ in range(50):
        time.sleep(3)
        out = adb("logcat", "-d", "-s", "TdStream:I", check=False)
        if "result=" in out:
            break
    good = out.count("OK ") == 2
    print("STRESS stream", n, "good" if good else "BAD\n" + out, flush=True)
    if not good:
        why()

# The cover swiped in the player: the next song's cover is seen beside it.
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "now", check=False)
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "shuffleall", check=False)
time.sleep(6)
w, h = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
swipe = subprocess.Popen(["adb", "shell", "input", "swipe", str(w * 8 // 10), str(h * 4 // 10), str(w * 3 // 10), str(h * 4 // 10), "4000"])
time.sleep(2.5)
shot("02-swipe")
swipe.wait()
time.sleep(2)
shot("03-after-swipe")
# The time bar: a tap at 3/4 of it goes to 3/4 of the song, also once another song of
# another length plays with the player still open (the bar kept the length of the first one).
def times():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", check=False)
    xml = adb("shell", "cat", "/sdcard/ui.xml", check=False)
    left = re.search(r'text="(\d+):(\d\d)"[^>]*bounds="\[(\d+),(\d+)\]', xml)
    right = re.search(r'text="-(\d+):(\d\d)"[^>]*bounds="\[\d+,\d+\]\[(\d+),(\d+)\]', xml)
    if not left or not right:
        return None
    l, r = list(map(int, left.groups())), list(map(int, right.groups()))
    return l[0] * 60 + l[1], r[0] * 60 + r[1], l[2], r[2], l[3]


def command(name):
    adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", name, check=False)


density = int(re.findall(r"\d+", adb("shell", "wm", "density"))[-1])
seeks = []
for name in ("Fmt mp3 - Tester.mp3", "Cut song.opus", "Fmt flac - Tester.flac"):
    command(f"playuri:content://media/external/audio/media/{after[name][0]}")
    time.sleep(2)
    command("pause")
    time.sleep(1)
    t = times()
    if t:
        adb("shell", "input", "tap", str(t[2] + (t[3] - t[2]) * 3 // 4), str(t[4] - 20 * density // 160))
        time.sleep(1.5)
        got = times()
        if got:
            seeks.append((t[0], got[0], got[0] + got[1]))
print("seeks (second before, second reached, length):", seeks)
check(len(seeks) == 3 and seeks[1][2] < 60 < seeks[0][2] and all(b < 10 and abs(p - n * .75) <= 3 for b, p, n in seeks),
      "the time bar goes to the second chosen, in every song")
shot("03-seek")
# Autoplay: the only song of the queue is near its end (just moved to 3/4 of its 90 s): another one is added after it.
adb("logcat", "-c", check=False)
command("play")
time.sleep(5)
command("pause")
time.sleep(1)
queue = re.findall(r"pause: .*index=(\d+)/(\d+)", adb("logcat", "-d", "-s", "TdCmd:I", check=False))
print("autoplay queue (index, songs):", queue)
check(bool(queue) and int(queue[-1][1]) > 1, "Autoplay adds similar songs at the end of the queue")
# The screens with something new, for a look by eye.
for route, name in (("library", "10-library"), ("playlists", "11-playlists"), ("queue", "06-queue"), ("stats", "07-stats"), ("settings-storage", "08-storage"), ("dj", "09-dj")):
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", route, check=False)
    time.sleep(4)
    shot(name)
    check(alive(), f"the screen opens: {route}")
    if route in ("library", "playlists"):
        for _ in range(3):
            said = adb("shell", "uiautomator", "dump", "/sdcard/ui-lib.xml", check=False)
            texts = re.findall(r'text="([^"]+)"', adb("shell", "cat", "/sdcard/ui-lib.xml", check=False))
            if texts:
                break
            time.sleep(2)
        print("library page:", said.strip(), texts[:40])
        if route == "library":
            check("Your Library" in texts, "the Library opens on the page All")
        else:
            # Spotify and YouTube have their own tabs: they are not repeated on this page.
            check("My playlists" in texts and "Spotify playlists" not in texts, "My playlists shows only the playlists that are yours")
            # A mix opened: its page, with every other action in the button ⋮ (a look by eye).
            card = re.search(r'text="Recently added"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]', adb("shell", "cat", "/sdcard/ui-lib.xml", check=False))
            if card:
                x1, y1, x2, y2 = map(int, card.groups())
                adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2), check=False)
                time.sleep(3)
                shot("12-mix-page")
                check(alive(), "a mix opens from My playlists")
adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)
# The newest theme, on the settings screen and on the home screen (a look by eye).
adb("shell", "am", "force-stop", PACKAGE)
SETTINGS = f"/data/data/{PACKAGE}/shared_prefs/tunedrift.xml"
xml = adb("shell", "su", "0", "cat", SETTINGS, check=False)
if "</map>" in xml:
    # Written back into the same file: it keeps its owner and its access rights.
    xml = re.sub(r'\s*<string name="palette">[^<]*</string>', "", xml).replace("</map>", '<string name="palette">glass-regent</string>\n</map>')
    (OUT / "settings.xml").write_text(xml)
    adb("push", str(OUT / "settings.xml"), "/data/local/tmp/settings.xml")
    adb("shell", f"su 0 sh -c 'cat /data/local/tmp/settings.xml > {SETTINGS}'", check=False)
    (OUT / "settings.xml").unlink()
adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity", check=False)
time.sleep(6)
shot("04-theme-home")
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "settings", check=False)
time.sleep(4)
shot("05-theme-settings")
check(alive(), "the app opens with the newest theme")

# Small, in the job's log too: looked at without downloading the results.
subprocess.run([sys.executable, "-m", "pip", "install", "-q", "pillow"], check=False)
for name in ("10-library", "02-swipe", "03-after-swipe", "04-theme-home", "05-theme-settings", "06-queue", "07-stats", "08-storage", "09-dj"):
    try:
        from PIL import Image
        im = Image.open(OUT / f"{name}.png").convert("RGB")
        im.thumbnail((300, 640))
        jpg = io.BytesIO()
        im.save(jpg, "JPEG", quality=70)
        print(f"IMAGE {name} {base64.b64encode(jpg.getvalue()).decode()}")
    except Exception as e:
        print("no image:", e)

# 7. AI karaoke (3.0): the voice remover downloads, loads from the app's folder and separates a song (reported only:
# the pack is published by the "Karaoke AI pack" workflow).
adb("logcat", "-c", check=False)
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "aitest", check=False)
ai = ""
for _ in range(100):
    time.sleep(3)
    ai = adb("logcat", "-d", "-s", "TdKaraoke:I", check=False)
    if "result=" in ai:
        break
print(ai)
print(("OK   " if "result=ok" in ai else "WARN ") + "AI karaoke removes the voice of a song")

c = crashes()
for b in c:
    print(b[:4000])
check(not c, "no crash of the app")
(OUT / "logcat.txt").write_text(adb("logcat", "-d", "-v", "time", check=False))

if problems:
    raise SystemExit("Problems: " + "; ".join(problems))
print("All good")
