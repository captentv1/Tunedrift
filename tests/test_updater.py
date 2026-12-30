import hashlib
import io
import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "server"))
NEW = b"new exe" * 1000


@pytest.fixture()
def up(tmp_path, monkeypatch):
    monkeypatch.setenv("MFP_DATA_DIR", str(tmp_path / "data"))
    import updater
    monkeypatch.setattr(updater, "STATE", {**updater.STATE, "state": "idle", "version": "", "error": ""})
    return updater


def _github(up, monkeypatch, digest=None, url="https://github.com/captentv1/Tunedrift/releases/download/v9.0.0.0/Tunedrift-Setup.exe"):
    rel = {"tag_name": "v9.0.0.0", "body": "- New\n\n---\nAndroid: …", "assets": [
        {"name": "Tunedrift-Setup.exe", "browser_download_url": url, "size": len(NEW),
         "digest": digest or "sha256:" + hashlib.sha256(NEW).hexdigest()}]}
    monkeypatch.setattr(up, "_open", lambda u, t: io.BytesIO(json.dumps(rel).encode() if u == up.LATEST else NEW))


def test_newer(up):
    assert up.newer("3.10.0.0", "3.9.9.9") and up.newer("3.6.4.1", "3.6.4")
    assert not up.newer("3.6.4", "3.6.4.0") and not up.newer("3.6.3.0", "3.6.4.0")


def test_downloads_only_a_newer_version(up, monkeypatch):
    _github(up, monkeypatch)
    up._run("9.0.0.0")
    assert up.STATE["state"] == "idle" and not up.ready("9.0.0.0")
    up._run("3.6.4.0")
    assert up.STATE["state"] == "ready" and up.ready("3.6.4.0") == "9.0.0.0" and up.STATE["notes"] == "- New"
    assert up._exe().read_bytes() == NEW
    assert not up.ready("9.0.0.0")  # once installed, nothing more to install


@pytest.mark.parametrize("bad", [{"digest": "sha256:" + "0" * 64}, {"digest": "none"}, {"url": "https://example.com/Tunedrift.exe"}])
def test_refuses_a_file_it_cannot_trust(up, monkeypatch, bad):
    _github(up, monkeypatch, **bad)
    up._run("3.6.4.0")
    assert up.STATE["state"] == "error" and not up.ready("3.6.4.0") and not up._exe().exists()


def test_installs_when_closed_only_a_checked_file(up, monkeypatch):
    _github(up, monkeypatch)
    up._run("3.6.4.0")
    monkeypatch.setattr(up, "usable", lambda: True)
    started = []
    monkeypatch.setattr(up, "_start", lambda exe, args: started.append((exe, args)))
    up.on_exit("9.0.0.0")
    assert not started  # nothing newer
    up.on_exit("3.6.4.0")
    assert started[0][0] == up._exe() and "/VERYSILENT" in started[0][1] and "/REOPEN" not in started[0][1]
    up._exe().write_bytes(b"x" * len(NEW))  # changed since it was checked
    up.on_exit("3.6.4.0")
    assert len(started) == 1 and not up.ready("3.6.4.0")
