"""Tunedrift on Windows updates itself (Tunedrift.exe, a single file).

1. The new Tunedrift.exe of the latest confirmed release is downloaded in the background, into the data folder, and
   checked with the SHA-256 that GitHub gives for it. The version in use is not touched.
2. When the window is closed (or with "Restart now"), the downloaded exe is started with --apply-update: it waits for
   the old one to end, copies itself in its place (same folder, same name: shortcuts keep working), then opens it
   again if asked. The new version must therefore start to replace the old one: if it can't, the old one stays.

The library, playlists and settings are in the data folder and are never touched. The page never gives an address:
the file only comes from the releases of Tunedrift on GitHub.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import urllib.request
from pathlib import Path

import mf_bridge
import paths

LATEST = "https://api.github.com/repos/captentv1/Tunedrift/releases/latest"
FILES = "https://github.com/captentv1/"
ASSET = "Tunedrift.exe"

# state: idle, checking, downloading, ready, error
STATE = {"state": "idle", "version": "", "percent": 0, "notes": "", "error": ""}
_LOCK = threading.Lock()
_restart = False


def usable() -> bool:
    """Only the Windows app can replace itself (from source: git pull; Android has its own updates)."""
    return sys.platform == "win32" and bool(getattr(sys, "frozen", False))


def _dir() -> Path:
    return paths.data_dir() / "update"


def _exe() -> Path:
    return _dir() / ASSET


def _info() -> Path:
    return _dir() / "ready.json"


def newer(a: str, b: str) -> bool:
    x, y = ([int(n) if n.isdigit() else 0 for n in v.lstrip("v").split(".")] for v in (a, b))
    size = max(len(x), len(y))
    return x + [0] * (size - len(x)) > y + [0] * (size - len(y))


def _sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while chunk := f.read(1 << 20):
            h.update(chunk)
    return h.hexdigest()


def _open(url: str, timeout: int):
    req = urllib.request.Request(url, headers={"User-Agent": "Tunedrift", "Accept": "*/*"})
    return urllib.request.urlopen(req, timeout=timeout, context=mf_bridge.ssl_context())


def latest() -> dict | None:
    """The latest confirmed release: its version, notes and Tunedrift.exe. None when it has no exe for Windows."""
    with _open(LATEST, 20) as r:
        d = json.load(r)
    version = str(d.get("tag_name") or "").lstrip("v")
    if not re.fullmatch(r"\d+(\.\d+)*", version):
        raise ValueError("no release found")
    for a in d.get("assets") or []:
        if a.get("name") != ASSET:
            continue
        url, digest = str(a.get("browser_download_url") or ""), str(a.get("digest") or "")
        if not url.startswith(FILES) or not re.fullmatch(r"sha256:[0-9a-f]{64}", digest):
            raise ValueError("the new version can't be checked")
        return {"version": version, "notes": str(d.get("body") or "").split("\n---\n")[0].strip()[:800],
                "url": url, "sha256": digest[7:], "size": int(a.get("size") or 0)}
    return None


def ready(current: str) -> str:
    """The version downloaded, checked and newer than this one ("" if none)."""
    try:
        d = json.loads(_info().read_text(encoding="utf-8"))
        if newer(d["version"], current) and _exe().stat().st_size == d["size"]:
            return d["version"]
    except (OSError, ValueError, KeyError, TypeError):
        pass
    return ""


def check(current: str) -> None:
    """Looks for a newer version and downloads it, in the background."""
    with _LOCK:
        if STATE["state"] in ("checking", "downloading"):
            return
        STATE.update(state="checking", error="", percent=0)
    threading.Thread(target=_run, args=(current,), daemon=True).start()


def _run(current: str) -> None:
    have = ready(current)
    try:
        new = latest()
        if new and newer(new["version"], current) and new["version"] != have:
            STATE.update(state="downloading", version=new["version"], notes=new["notes"])
            _download(new)
            have = new["version"]
        elif new and have:
            STATE.update(notes=new["notes"])
        STATE.update(state="ready" if have else "idle", version=have)
    except Exception as e:
        print(f"update: {e!r}")
        # No connection, but a version is already here: it can still be installed.
        have = ready(current)
        STATE.update(state="ready" if have else "error", version=have, error=str(e) or type(e).__name__)


def _download(new: dict) -> None:
    _dir().mkdir(parents=True, exist_ok=True)
    part = _dir() / (ASSET + ".part")
    try:
        done = 0
        with _open(new["url"], 60) as r, open(part, "wb") as f:
            while chunk := r.read(1 << 18):
                f.write(chunk)
                done += len(chunk)
                if new["size"]:
                    STATE["percent"] = min(99, done * 100 // new["size"])
        if _sha256(part) != new["sha256"]:
            raise ValueError("the downloaded file is damaged")
        size = part.stat().st_size
        _info().unlink(missing_ok=True)  # a version downloaded before stays ready until this one is checked
        os.replace(part, _exe())
    finally:
        part.unlink(missing_ok=True)
    info = _dir() / "ready.tmp"
    info.write_text(json.dumps({"version": new["version"], "sha256": new["sha256"], "size": size}), encoding="utf-8")
    os.replace(info, _info())


def restart(current: str) -> bool:
    """"Restart now": closes the window; on_exit() then installs the new version and opens it."""
    global _restart
    if not ready(current):
        return False
    _restart = True

    def later():
        time.sleep(0.6)  # the page gets its answer first
        try:
            import webview
            if webview.windows:
                for w in list(webview.windows):
                    w.destroy()
                return
        except Exception as e:
            print(f"update: {e!r}")
        on_exit(current)  # no window (opened in the browser)
        os._exit(0)
    threading.Thread(target=later, daemon=True).start()
    return True


def on_exit(current: str) -> None:
    """Tunedrift is closing: a version that is ready takes its place."""
    if not usable() or not ready(current):
        return
    try:
        if _sha256(_exe()) != json.loads(_info().read_text(encoding="utf-8"))["sha256"]:
            _info().unlink(missing_ok=True)
            return
        _start(_exe(), ["--apply-update", sys.executable] + (["--reopen"] if _restart else []))
    except Exception as e:
        print(f"update: {e!r}")


def _start(exe: Path, args: list) -> None:
    # A new app of its own, not a part of this one: it unpacks itself again and outlives us.
    env = {**os.environ, "PYINSTALLER_RESET_ENVIRONMENT": "1"}
    subprocess.Popen([str(exe), *args], env=env, cwd=str(Path(exe).parent), close_fds=True)


def apply(target: str, reopen: bool, wait: float = 90) -> int:
    """Run by the downloaded exe: takes the place of the old one as soon as it is closed. 0 when done."""
    dest, tmp = Path(target), Path(target + ".new")
    code, end = 1, time.monotonic() + wait
    try:
        if dest.is_file():
            shutil.copyfile(sys.executable, tmp)
            while True:
                try:
                    os.replace(tmp, dest)  # whole file at once: never a half-written Tunedrift.exe
                    code = 0
                    break
                except OSError as e:  # still open
                    if time.monotonic() > end:
                        print(f"update: could not replace {dest.name}: {e!r}")
                        break
                    time.sleep(0.5)
    except OSError as e:
        print(f"update: {e!r}")
    finally:
        try:
            tmp.unlink(missing_ok=True)
        except OSError:
            pass
    if reopen and dest.is_file():
        _start(dest, [])
    return code


def clean(current: str) -> None:
    """After an update, the downloaded file is no longer needed (it may still be closing: a few tries)."""
    def run():
        for _ in range(6):
            time.sleep(10)
            if STATE["state"] in ("checking", "downloading") or ready(current) or not _dir().exists():
                return
            shutil.rmtree(_dir(), ignore_errors=True)
    if usable():
        threading.Thread(target=run, daemon=True).start()
