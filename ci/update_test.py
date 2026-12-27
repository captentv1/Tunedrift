"""On Windows: the built exe updates an "older" copy of itself, as on a real computer.

The old copy is the same exe with a few bytes added at the end (still a working exe, but another file), started from
a folder with a space and an accent in its name. It is told to restart while a new version is "ready": it must close,
be replaced by the new file, and open again. The user's files must still be there.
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
        time.sleep(1)
    raise SystemExit("Tunedrift did not open")


new = Path(sys.argv[1]).resolve()
tmp = Path(tempfile.mkdtemp())
data = tmp / "data"
old = tmp / "Mes téléchargements" / "Tunedrift.exe"
old.parent.mkdir()
shutil.copyfile(new, old)
with open(old, "ab") as f:
    f.write(b"\0" * 16)
assert sha(old) != sha(new)
(data / "update").mkdir(parents=True)
keep = {"folders": [str(tmp)], "lan_token": "", "mine": "kept"}
(data / "settings.json").write_text(json.dumps(keep), encoding="utf-8")
shutil.copyfile(new, data / "update" / "Tunedrift.exe")
(data / "update" / "ready.json").write_text(json.dumps(
    {"version": "999.0.0.0", "sha256": sha(new), "size": new.stat().st_size}), encoding="utf-8")
os.environ["MFP_DATA_DIR"] = str(data)
# The step before leaves its Tunedrift running (only its launcher is stopped): it would answer instead of this one.
subprocess.run(["taskkill", "/F", "/T", "/IM", new.name], check=False)
time.sleep(3)
log = data / "tunedrift.log"
try:
    # With its window, as a user has it.
    subprocess.Popen([str(old)])
    first = token(90)
    state = json.loads(call("/api/update", first))
    print("before:", state)
    assert state["usable"] and state["ready"] == "999.0.0.0"
    call("/api/update", first, {"do": "restart"})
    token(120, first)
    assert sha(old) == sha(new), "the old exe was not replaced"
    assert json.loads((data / "settings.json").read_text(encoding="utf-8")).get("mine") == "kept", "settings lost"
    assert not Path(str(old) + ".new").exists(), "a temporary file stays"
    print("updated, opened again, settings kept")
finally:
    if log.exists():
        print(log.read_text(encoding="utf-8", errors="replace")[-3000:])
    subprocess.run(["taskkill", "/F", "/IM", "Tunedrift.exe"], check=False)
