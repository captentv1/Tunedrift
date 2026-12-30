import io
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "server"))
import pair  # noqa: E402


def test_names_stay_in_the_folder():
    assert pair.safe_file_name("../../x - y.mp3") == "x - y.mp3"

    assert not pair.safe_file_name("evil.exe").endswith(".exe")


def test_upload_written_once(tmp_path):
    data = b"ID3" + b"0" * 2000
    f = pair.save_upload(io.BytesIO(data), tmp_path, "../Song - A.mp3", len(data))
    assert f == tmp_path / pair.FROM_PHONE / "Song - A.mp3" and f.read_bytes() == data
    again = pair.save_upload(io.BytesIO(data), tmp_path, "Song - A.mp3", len(data))
    assert again == f and len(list((tmp_path / pair.FROM_PHONE).iterdir())) == 1
    assert pair.save_upload(io.BytesIO(b"x"), tmp_path, "virus.exe", 1) is None


def test_cut_upload_leaves_nothing(tmp_path):
    try:
        pair.save_upload(io.BytesIO(b"abc"), tmp_path, "Cut.mp3", 10)
    except OSError:
        pass
    assert not any((tmp_path / pair.FROM_PHONE).iterdir())


def test_only_sync_addresses():
    ok = ["/", "/api/tracks", "/api/audio/abc", "/api/sync/upload", "/api/playlists/p1"]
    no = ["/api/state", "/api/pair", "/api/backup", "/api/tracks/abc", "/api/mf/search"]
    assert all(pair.ALLOWED.match(p) for p in ok) and not any(pair.ALLOWED.match(p) for p in no)


def test_remote_orders_go_to_the_other_side():
    r = pair.Remote()
    assert r.beat("pc", {"title": "A", "playing": True})["other"] is None
    assert r.order("pc", {"a": "next"}) and not r.order("pc", {"a": "rm -rf"})
    got = r.beat("phone", {"title": "B"})
    assert got["other"]["title"] == "A" and got["orders"] == []
    assert r.beat("pc", {})["orders"] == [{"a": "next"}] and r.beat("pc", {})["orders"] == []
    assert pair.ALLOWED.match("/api/remote/phone") and pair.ALLOWED.match("/api/remote/pc/order")


def test_stream_orders_keep_only_song_addresses():
    r = pair.Remote()
    assert not r.order("phone", {"a": "stream", "items": [{"url": "file:///etc/passwd"}]})
    assert r.order("phone", {"a": "stream", "i": 1, "items": [{"url": "http://192.168.1.5:5092/api/audio/x?t=k", "title": "A", "evil": 1}]})
    o = r.beat("phone", {})["orders"][0]
    assert o["i"] == 1 and o["items"][0]["title"] == "A" and "evil" not in o["items"][0]


def test_qr_code_can_be_resized_without_being_cut():
    """The page gives the picture its own size: without a viewBox, only its top left corner was shown."""
    import re
    svg = pair.qr_svg("http://192.168.1.103:5092/?t=" + "x" * 24)
    tag = re.match(r"<svg [^>]*>", svg).group(0)
    assert re.search(r'viewBox="0 0 \d+ \d+"', tag) and " width=" not in tag and " height=" not in tag


def test_free_space_of_a_folder_not_made_yet(tmp_path):
    assert pair.free_bytes(tmp_path / "Music" / "Downloads") > 0
