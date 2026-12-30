"""On Windows, the real path of a user, with their files kept at every step:

1. Tunedrift 3.9.3 (the published single file) runs from a folder with a space and an accent; the new version is ready
   and it is told to restart: the installer takes over, the old file becomes a shortcut, Tunedrift opens again.
2. Three clicks in a row open a single Tunedrift.
3. The installed version updates itself with the installer and opens again.
4. Removing Tunedrift keeps the user's files.

It also prints how long each version takes to open.
"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

URL = "http://127.0.0.1:5091"
OLD = "https://github.com/captentv1/Tunedrift/releases/download/v3.9.3.0/Tunedrift.exe"


def sha(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def call(path: str, token: str = "", data=None):
    req = urllib.request.Request(URL + path, headers={"X-MFP-Token": token, "Content-Type": "application/json"},
                                 data=None if data is None else json.dumps(data).encode())
    with urllib.request.urlopen(req, timeout=5) as r:
        return r.read().decode("utf-8")


def token(seconds: int, not_this: str = "") -> str:
    """Waits for the page; its token changes at each start, so another token means it was opened again."""
    end = time.time() + seconds
    while time.time() < end:
        try:
            m = re.search(r"MFP_TOKEN='([^']+)'", call("/"))
            if m and m.group(1) != not_this:
                return m.group(1)
        except OSError:
            pass
        time.sleep(0.2)
    raise SystemExit("Tunedrift did not open")


def running() -> int:
    out = subprocess.run(["tasklist", "/FI", "IMAGENAME eq Tunedrift.exe", "/NH"], capture_output=True, text=True).stdout
    return out.count("Tunedrift.exe")


def close() -> None:
    subprocess.run(["taskkill", "/F", "/T", "/IM", "Tunedrift.exe"], check=False, capture_output=True)
    time.sleep(3)


def kept() -> None:
    assert json.loads((data / "settings.json").read_text(encoding="utf-8")).get("mine") == "kept", "settings lost"
    assert (data / "collections.json").read_text(encoding="utf-8").count("Ma playlist") == 1, "playlists lost"


def own_window(since: int) -> None:
    """The log since `since`: Tunedrift opened in its own window, not in the browser, and its page was loaded there."""
    end = time.time() + 30
    while time.time() < end:
        text = log.read_text(encoding="utf-8", errors="replace")[since:]
        assert "no window" not in text and "could not start" not in text, text
        if "window after" in text and "/api/tracks" in text:
            return
        time.sleep(0.5)
    raise SystemExit("Tunedrift's window did not show the player:\n" + text)


def log_size() -> int:
    return len(log.read_text(encoding="utf-8", errors="replace")) if log.exists() else 0


def screenshot(name: str) -> None:
    from PIL import ImageGrab
    ImageGrab.grab().save(name)


def make_ready(name: str) -> None:
    (data / "update").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(setup, data / "update" / name)
    (data / "update" / "ready.json").write_text(json.dumps(
        {"version": "999.0.0.0", "sha256": sha(setup), "size": setup.stat().st_size}), encoding="utf-8")


setup = Path(sys.argv[1]).resolve()
app = Path(os.environ["LOCALAPPDATA"]) / "Programs" / "Tunedrift" / "Tunedrift.exe"
tmp = Path(tempfile.mkdtemp())
data = tmp / "data"
data.mkdir()
old = tmp / "Mes téléchargements" / "Tunedrift.exe"
old.parent.mkdir()
urllib.request.urlretrieve(OLD, old)
(data / "settings.json").write_text(json.dumps({"folders": [str(tmp)], "lan_token": "", "mine": "kept"}), encoding="utf-8")
(data / "collections.json").write_text(json.dumps({"favorites": [], "playlists": [
    {"id": "p1", "name": "Ma playlist", "tracks": []}]}), encoding="utf-8")
os.environ["MFP_DATA_DIR"] = str(data)
log = data / "tunedrift.log"
close()
try:
    # 1. From the single file to the installed version. (Its first start also has the antivirus: timed twice.)
    for n in (1, 2):
        t = time.time()
        subprocess.Popen([str(old)])
        first = token(120)
        print(f"TIME single file 3.9.3, start {n}: {time.time() - t:.1f} s", flush=True)
        if n == 1:
            close()
    make_ready("Tunedrift.exe")
    state = json.loads(call("/api/update", first))
    assert state["usable"] and state["ready"] == "999.0.0.0", state
    call("/api/update", first, {"do": "restart"})
    token(180, first)
    assert app.is_file(), "not installed"
    link = old.with_suffix(".lnk")
    for _ in range(60):
        if link.exists() and not old.exists():
            break
        time.sleep(1)
    assert link.exists() and not old.exists(), "the old file was not replaced by a shortcut"
    kept()
    print("moved to the installed version, opened again, files kept", flush=True)
    close()

    # 2. How fast, and only one window however many clicks.
    for n in (1, 2):
        t, at = time.time(), log_size()
        subprocess.Popen([str(app)])
        tok = token(60)
        print(f"TIME installed, start {n}: {time.time() - t:.1f} s", flush=True)
        own_window(at)
        print(f"TIME installed, start {n}, player shown in the window: {time.time() - t:.1f} s", flush=True)
        if n == 1:
            close()
    time.sleep(2)
    for _ in range(3):
        subprocess.Popen([str(app)])
    time.sleep(8)
    assert running() == 1, f"{running()} Tunedrift running"
    assert token(5) == tok, "Tunedrift was started again"
    print("one Tunedrift after 4 clicks", flush=True)
    screenshot("window.png")

    # 3. The installed version updates itself.
    shutil.rmtree(data / "update", ignore_errors=True)
    make_ready("Tunedrift-Setup.exe")
    (app.parent / "_internal" / "left-over.txt").write_text("from the old version")
    at = log_size()
    call("/api/update", tok, {"do": "restart"})
    token(180, tok)
    own_window(at)
    assert not (app.parent / "_internal" / "left-over.txt").exists(), "the files were not replaced"
    kept()
    print("updated, opened again, files kept", flush=True)
    time.sleep(3)
    close()

    # 4. Removed: the user's files stay.
    subprocess.run([str(app.parent / "unins000.exe"), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART"], check=True)
    for _ in range(30):
        if not app.exists():
            break
        time.sleep(1)
    assert not app.exists(), "not removed"
    kept()
    print("removed, files kept", flush=True)
finally:
    if log.exists():
        print(log.read_text(encoding="utf-8", errors="replace")[-4000:])
    close()
