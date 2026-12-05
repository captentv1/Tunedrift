"""Opens Spotify's sign-in page inside the app on an emulator, and prints what the page did (screenshots + log).
Usage: spotify_diag.py <apk> <out_dir>"""
import subprocess, sys, time
from pathlib import Path

APK, OUT = sys.argv[1], Path(sys.argv[2])
OUT.mkdir(parents=True, exist_ok=True)
PKG = "com.musicflow.play"


def adb(*a, timeout=300):
    return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace", timeout=timeout).stdout


def shot(n):
    (OUT / f"{n}.png").write_bytes(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)


adb("wait-for-device")
print(adb("shell", "dumpsys", "package", "com.google.android.webview").split("versionName=")[1].split()[0] if "versionName=" in adb("shell", "dumpsys", "package", "com.google.android.webview") else "webview ?")
print(adb("install", "-r", "-g", APK))
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
time.sleep(8)
adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity", "--es", "route", "spotify-login")
for i in range(4):
    time.sleep(10)
    shot(f"spotify-{i}")
print(adb("logcat", "-d", "-v", "brief", "-s", "TdWebLogin:*", "chromium:*", "cr_*:*"))
(OUT / "logcat.txt").write_text(adb("logcat", "-d", "-v", "time"))
