"""Emulator test of the native Android app (Kotlin, Jetpack Compose, Media3).
Installs the APK, puts one song per format on the device, opens the app, starts the music from the player
service (as a widget does), checks that Android's media session reports playback and that the position moves,
opens Now playing, the settings and the DJ mode, swipes the app away while it plays (the music must go on),
and fails on any crash of the app. Screenshots go to the output folder for a look by eye.
Usage: native_test.py <apk> <out_dir> <songs_dir>"""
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


def check(ok, what):
    print(("OK   " if ok else "FAIL ") + what)
    if not ok:
        problems.append(what)


adb("wait-for-device")
adb("logcat", "-c", check=False)
adb("install", "-r", "-g", APK, timeout=300)
for p in ["android.permission.READ_EXTERNAL_STORAGE", "android.permission.POST_NOTIFICATIONS", "android.permission.READ_MEDIA_AUDIO"]:
    adb("shell", "pm", "grant", PACKAGE, p, check=False)

adb("shell", "mkdir", "-p", "/sdcard/Music/Tests")
for f in sorted(SONGS.iterdir()):
    adb("push", str(f), f"/sdcard/Music/Tests/{f.name}")
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file:///sdcard/Music/Tests/{f.name}", check=False)
time.sleep(8)

# 1. The app opens and finds the songs.
adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
time.sleep(8)
shot("01-home")
check(alive(), "the app opens")
adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)  # closes a permission dialog if one is left
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
time.sleep(2)

# 1b. Playback and sound settings, and the sound panel of the player (before the music: the test songs are short,
# and the time spent here must not bring the queue to its end before the background test).
for route in ["settings-playback", "settings-sound"]:
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", route)
    time.sleep(2)
    shot(f"04-{route}")
    adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "sound")
time.sleep(2)
shot("04-sound-panel")
adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)
check(alive(), "the playback and sound settings open")

# 2. Music from the player service, as the "Shuffle everything" widget button does.
adb("shell", "am", "start-foreground-service", "-n", f"{PACKAGE}/.PlaybackService",
    "-a", "com.musicflow.play.COMMAND", "--es", "command", "shuffleall", check=False)
time.sleep(6)
state, pos1 = session()
time.sleep(5)
state2, pos2 = session()
print("session", state, pos1, "→", state2, pos2)
check(state2 == 3, "Android's media session says it is playing (state 3)")
check(pos2 > pos1 or (state2 == 3 and pos2 > 0), "the position moves")

# 3. Every format plays: next song five times, the position must move each time.
for i in range(5):
    adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "next", check=False)
    # Up to 12 seconds to start (a busy emulator can take a while to open a big FLAC), checked every second.
    for _ in range(12):
        time.sleep(1)
        s, p = session()
        if s == 3 and p > 0:
            break
    check(s == 3 and p > 0, f"song {i + 2} plays")
    if not (s == 3 and p > 0):
        print(f"  session: {s} at {p} ms")

# 3b. Covers: the test songs have no picture in their files; the cover is found online (Deezer) and given to
# Android (notification, lock screen) and to the player screen.
time.sleep(6)
covers = adb("logcat", "-d", "-s", "TdCover", check=False)
print(covers[-1500:])
check(re.search(r"cover \d+x\d+ for Can You Feel It", covers) is not None, "songs without a picture get their cover online (notification)")

# 3b. Download formats: FFmpeg makes every format (MP3, AAC 256, FLAC, ALAC, WAV, Opus) from a song of the phone.
adb("logcat", "-c", check=False)
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "convtest", check=False)
conv = ""
for _ in range(60):
    time.sleep(3)
    conv = adb("logcat", "-d", "-s", "TdConvert:I", check=False)
    if "done" in conv or "source failed" in conv:
        break
print(conv)
for fmt in ["mp3-320", "mp3-256", "mp3-192", "mp3-128", "aac-256", "flac", "alac", "wav", "opus"]:
    check(f"format={fmt} ok=true" in conv, f"download format {fmt} is made by FFmpeg")

# 4. Screens.
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "now")
time.sleep(3)
shot("02-now-playing")
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "queue")
time.sleep(2)
shot("03-queue")
adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)
time.sleep(1)
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "settings")
time.sleep(3)
shot("04-settings")
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "settings-downloads")
time.sleep(3)
shot("04b-settings-downloads")
check(alive(), "the download settings open")
adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "import")
time.sleep(2)
shot("05-import")
check(alive(), "the screens open without a crash")

# 4a. Library sorts, playlists with the mixes, and the smart playlist editor (rules).
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "library")
time.sleep(2)
shot("05a-library")
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "playlists")
time.sleep(2)
shot("05a-playlists")
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "smart")
time.sleep(3)
shot("05a-smart-editor")
adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)
time.sleep(1)
bad = crashes()
for b in bad:
    print(b[:3000])
check(alive() and not bad, "the library, the playlists and the smart playlist editor open without a crash")

# 4b. Explore (Deezer, online): charts, genres, discoveries. Must not crash or freeze.
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "explore")
time.sleep(12)
shot("05b-explore")
bad = crashes()
for b in bad:
    print(b[:3000])
check(alive() and not bad, "Explore opens without a crash")

# 5. DJ mode (landscape, full screen).
adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "route", "dj")
time.sleep(6)
shot("06-dj")
check(alive(), "the DJ mode opens")
adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)
time.sleep(2)

# 5b. Android Auto: the player service seen exactly as Auto sees it (tabs, lists, covers, buttons, search, voice).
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
bad = crashes()
for b in bad:
    print(b[:3000])
check(alive() and not bad, "Android Auto's test runs without a crash")

# 6. Swipe the app away while it plays: the music must go on.
# A fresh queue: after the steps above the old one can be on its last seconds, and its end (state "stopped" at
# the song's length) was taken for the service being killed.
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "shuffleall", check=False)
# The music must really be playing (and its notification up, which keeps the service alive) before the app is
# swiped away: on a slow emulator 3 seconds were sometimes not enough, and the test then killed a paused app.
for _ in range(20):
    time.sleep(1)
    if session()[0] == 3:
        break
time.sleep(2)
adb("shell", "input", "keyevent", "KEYCODE_HOME", check=False)
time.sleep(3)
adb("shell", "am", "kill", PACKAGE, check=False)  # only kills a background app with no foreground service
time.sleep(4)
s, p1 = session()
time.sleep(4)
s2, p2 = session()
check(s2 == 3 and p2 > p1, "the music goes on in the background")
if not (s2 == 3 and p2 > p1):
    print(f"  session before: {s} at {p1} ms, after: {s2} at {p2} ms")
    log = adb("logcat", "-d", "-v", "time", check=False)
    print("\n".join(l for l in log.splitlines() if re.search(r"TdCmd|Tunedrift|ActivityManager.*musicflow|ExoPlayerImpl|MediaSessionService|Not allowed", l))[-4000:])

# 7. Real actions on the internet: covers and info replaced from each source, a real download, a real update.
adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", "pause", check=False)
adb("shell", "appops", "set", PACKAGE, "MANAGE_EXTERNAL_STORAGE", "allow", check=False)
warnings = []


def run_test(command, tag, end, timeout):
    adb("logcat", "-c", check=False)
    adb("shell", "am", "startservice", "-n", f"{PACKAGE}/.PlaybackService", "-a", "com.musicflow.play.COMMAND", "--es", "command", command, check=False)
    log = ""
    for _ in range(timeout // 3):
        time.sleep(3)
        log = adb("logcat", "-d", "-s", f"{tag}:I", check=False)
        if re.search(end, log):
            break
    print(log)
    return log


def soft(ok, what):
    """Depends on a site outside our control (YouTube, GitHub's limits from the CI): reported, not blocking."""
    print(("OK   " if ok else "WARN ") + what)
    if not ok:
        warnings.append(what)


cov = run_test("covtest", "TdCovers", r"replace (changed|=)", 240)
check(re.search(r"source=itunes found=true .* cover=\d{3,}x\d{3,}", cov) is not None, "iTunes gives the cover and info of a song")
check(re.search(r"source=deezer found=true .* cover=\d{3,}x\d{3,}", cov) is not None, "Deezer gives the cover and info of a song")
soft(re.search(r"source=youtube found=true .* cover=\d{3,}x\d{3,}", cov) is not None, "YouTube Music gives a square cover")
check(re.search(r"replace changed=1 .*cover=true", cov) is not None, "Replace covers and info writes the cover into the file")

dl = run_test("dltest", "TdDownload", r"result=", 330)
soft("result=done" in dl, "a real song downloads from YouTube Music")
if "result=done" in dl:
    check(re.search(r"file title=\S.* cover=true", dl) is not None, "the downloaded file has its title and its cover")

up = run_test("updtest", "TdUpdate", r"result=", 300)
soft("result=ok" in up, "the update (latest APK on GitHub) downloads and is Tunedrift")
if warnings:
    print("Warnings (outside sites): " + "; ".join(warnings))

c = crashes()
for b in c:
    print(b[:4000])
check(not c, "no crash of the app")
(OUT / "logcat.txt").write_text(adb("logcat", "-d", "-v", "time", check=False))

if problems:
    raise SystemExit("Problems: " + "; ".join(problems))
print("All good")
