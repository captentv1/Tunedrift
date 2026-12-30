import importlib
import json
import shutil
import subprocess
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
FFMPEG = shutil.which("ffmpeg")
pytestmark = pytest.mark.skipif(not FFMPEG, reason="ffmpeg is needed to make test songs")

PNG = bytes.fromhex("89504e470d0a1a0a0000000d4948445200000001000000010802000000907753de0000000c4944415408d763f8cfc000000301010018dd8db00000000049454e44ae426082")


def _song(path: Path, seconds=3):
    subprocess.run([FFMPEG, "-y", "-loglevel", "error", "-f", "lavfi", "-i", f"sine=frequency=440:duration={seconds}",
                    "-c:a", "libmp3lame", "-b:a", "64k", str(path)], check=True)


@pytest.fixture()
def client(tmp_path, monkeypatch):
    music = tmp_path / "Music"
    (music / "Album A").mkdir(parents=True)
    monkeypatch.setenv("MFP_DATA_DIR", str(tmp_path / "data"))
    sys.path.insert(0, str(ROOT / "server"))
    for name in ("mfp_server", "paths", "library_index", "collections_store", "downloads", "importer", "mf_bridge"):
        sys.modules.pop(name, None)
    app_module = importlib.import_module("mfp_server")
    import tag_quality
    first = music / "Album A" / "01 First.mp3"
    _song(first)
    tag_quality.write_value(first, {"song_title": "First Song", "artist_name": "Artiste Été, Guest", "album": "Album A",
                                    "track_info": "1/2", "year": "2024-03-01"})
    tag_quality.cover_art(first, PNG, "image/png")
    first.with_suffix(".lrc").write_text("[00:00.50]Hello\n[00:01.50]World\n", encoding="utf-8")
    _song(music / "Untagged - Other Artist.mp3")
    (music / "notes.txt").write_text("not audio")
    app_module.settings.data["folders"] = [str(music)]
    app_module.index.scan([str(music)])
    app_module.app.config["TESTING"] = True
    c = app_module.app.test_client()
    c.environ_base["HTTP_HOST"] = "127.0.0.1:5091"
    c.environ_base["REMOTE_ADDR"] = "127.0.0.1"
    c.mod = app_module
    c.h = {"X-MFP-Token": app_module.CONFIG["token"], "Host": "127.0.0.1:5091"}
    yield c
    sys.path.remove(str(ROOT / "server"))


def _tracks(c):
    return {t["title"]: t for t in c.get("/api/tracks", headers=c.h).get_json()["tracks"]}


def test_token_and_host_are_required(client):
    assert client.get("/api/tracks", headers={"Host": "127.0.0.1:5091"}).status_code == 403
    assert client.get("/api/tracks", headers={**client.h, "Host": "evil.example:5091"}).status_code == 403
    assert client.get("/api/tracks?t=" + client.mod.CONFIG["token"], headers={"Host": "127.0.0.1:5091"}).status_code == 200


def test_page_has_token_only_for_this_computer(client):
    assert client.mod.CONFIG["token"] in client.get("/", headers={"Host": "127.0.0.1:5091"}).get_data(as_text=True)
    client.mod.CONFIG["lan"] = True
    try:
        page = client.get("/", headers={"Host": "192.168.1.20:5091"}, environ_base={"REMOTE_ADDR": "192.168.1.30"})
        assert page.status_code == 200 and client.mod.CONFIG["token"] not in page.get_data(as_text=True)
    finally:
        client.mod.CONFIG["lan"] = False


def test_library_reads_tags_subfolders_and_file_names(client):
    t = _tracks(client)
    assert set(t) == {"First Song", "Untagged"}
    first = t["First Song"]
    assert first["artists"] == ["Artiste Été", "Guest"] and first["album"] == "Album A"
    assert first["track_no"] == 1 and first["year"] == "2024" and first["cover"] and first["lrc"]
    assert t["Untagged"]["artist"] == "Other Artist"


def test_audio_supports_range_requests(client):
    tid = _tracks(client)["First Song"]["id"]
    r = client.get(f"/api/audio/{tid}", headers={**client.h, "Range": "bytes=0-99"})
    assert r.status_code == 206 and len(r.data) == 100 and r.mimetype == "audio/mpeg"
    assert client.get("/api/audio/0000000000000000", headers=client.h).status_code == 404


def test_cover_and_synced_lyrics(client):
    t = _tracks(client)
    r = client.get(f"/api/cover/{t['First Song']['id']}", headers=client.h)
    assert r.status_code == 200 and r.data == PNG and r.mimetype == "image/png"
    assert client.get(f"/api/cover/{t['Untagged']['id']}", headers=client.h).status_code == 404
    ly = client.get(f"/api/lyrics/{t['First Song']['id']}", headers=client.h).get_json()
    assert ly["source"] == "file" and "[00:01.50]World" in ly["synced"] and ly["plain"] == "Hello\nWorld"


def test_online_lyrics_are_cached_not_written(client, monkeypatch):
    tid = _tracks(client)["Untagged"]["id"]
    monkeypatch.setattr(client.mod.lyrics, "find_items", lambda *a: {"plain": "", "synced": "[00:00.10]La"})
    r = client.post(f"/api/lyrics/{tid}/find", headers=client.h, json={})
    assert r.get_json()["synced"] == "[00:00.10]La"
    assert client.get(f"/api/lyrics/{tid}", headers=client.h).get_json()["source"] == "online"
    assert not _tracks(client)["Untagged"]["lrc"]


def test_favorites_and_playlists(client):
    t = _tracks(client)
    a, b = t["First Song"]["id"], t["Untagged"]["id"]
    assert client.post("/api/favorites", headers=client.h, json={"id": a}).get_json()["favorites"] == [a]
    p = client.post("/api/playlists", headers=client.h, json={"name": "Road trip", "tracks": [a]}).get_json()["playlist"]
    p = client.post(f"/api/playlists/{p['id']}", headers=client.h, json={"add": [b, a]}).get_json()["playlist"]
    assert p["tracks"] == [a, b]
    p = client.post(f"/api/playlists/{p['id']}", headers=client.h, json={"name": "Trip", "tracks": [b]}).get_json()["playlist"]
    assert p["name"] == "Trip" and p["tracks"] == [b]
    saved = client.get("/api/collections", headers=client.h).get_json()
    assert saved["favorites"] == [a] and saved["playlists"][0]["name"] == "Trip"
    assert client.delete(f"/api/playlists/{p['id']}", headers=client.h).status_code == 200
    assert client.post("/api/favorites", headers=client.h, json={"id": a, "on": False}).get_json()["favorites"] == []


def test_ratings_plays_and_smart_playlists(client):
    t = _tracks(client)
    a, b = t["First Song"]["id"], t["Untagged"]["id"]
    assert client.post("/api/ratings", headers=client.h, json={"id": a, "stars": 4}).get_json()["ratings"] == {a: 4}
    assert client.post("/api/ratings", headers=client.h, json={"id": b, "stars": 9}).get_json()["ratings"][b] == 5
    assert b not in client.post("/api/ratings", headers=client.h, json={"id": b, "stars": 0}).get_json()["ratings"]
    assert client.get("/api/collections", headers=client.h).get_json()["ratings"] == {a: 4}
    client.post("/api/plays", headers=client.h, json={"id": a, "secs": 120})
    assert client.post("/api/plays", headers=client.h, json={"id": a, "secs": 60}).get_json()["count"][0] == 2
    d = client.get("/api/plays?since=0", headers=client.h).get_json()
    assert d["counts"][a][0] == 2 and d["counts"][a][2] == 180 and len(d["log"]) == 2
    assert "log" not in client.get("/api/plays", headers=client.h).get_json()
    rules = {"match": "all", "rules": [{"f": "rating", "op": "gt", "v": "3"}, {"f": "bad", "op": "is", "v": "x"}], "limit": "25"}
    p = client.post("/api/playlists", headers=client.h, json={"name": "Best", "rules": rules}).get_json()["playlist"]
    assert p["rules"] == {"match": "all", "rules": [{"f": "rating", "op": "gt", "v": "3"}], "sort": "", "limit": 25}
    p = client.post(f"/api/playlists/{p['id']}", headers=client.h, json={"rules": {"match": "any", "rules": []}}).get_json()["playlist"]
    assert p["rules"]["match"] == "any"


def test_backup_and_restore_find_the_songs_again(client, tmp_path):
    t = _tracks(client)
    a, b = t["First Song"]["id"], t["Untagged"]["id"]
    client.post("/api/favorites", headers=client.h, json={"id": a})
    client.post("/api/ratings", headers=client.h, json={"id": b, "stars": 5})
    client.post("/api/plays", headers=client.h, json={"id": a, "secs": 100})
    client.post("/api/playlists", headers=client.h, json={"name": "Mine", "tracks": [b, a]})
    saved = client.post("/api/backup", headers=client.h, json={"save": True, "prefs": {"theme": '"oled"'}}).get_json()
    assert saved["files"] and Path(saved["file"]).is_file()
    data = json.loads(Path(saved["file"]).read_text(encoding="utf-8"))
    # another phone: the same songs have other ids
    data["songs"] = {"old-" + k: v for k, v in data["songs"].items()}
    data["songs"]["old-gone"] = ["/nowhere/x.mp3", "Gone", "Nobody"]
    c = data["collections"]
    c["favorites"] = ["old-" + x for x in c["favorites"]]
    c["ratings"] = {"old-" + k: v for k, v in c["ratings"].items()}
    c["playlists"][0]["tracks"] = ["old-" + x for x in c["playlists"][0]["tracks"]] + ["old-gone"]
    c["playlists"][0]["id"] = "other"
    data["plays"]["log"] = [[e[0] - 50, "old-" + e[1], e[2]] for e in data["plays"]["log"]]
    data["plays"]["counts"] = {}
    r = client.post("/api/backup", headers=client.h, json={"data": data}).get_json()
    assert r["prefs"] == {"theme": '"oled"'} and r["restored"]["missing"] == 1 and r["restored"]["plays"] == 1
    col = client.get("/api/collections", headers=client.h).get_json()
    assert col["favorites"] == [a] and col["ratings"] == {b: 5}
    assert [p["tracks"] for p in col["playlists"] if p["id"] == "other"] == [[b, a]]
    assert client.post("/api/backup", headers=client.h, json={"data": {"x": 1}}).status_code == 400
    by_name = client.post("/api/backup", headers=client.h, json={"name": Path(saved["file"]).name}).get_json()
    assert by_name["restored"]["favorites"] == 0


def test_changelog_since_a_version():
    sys.path.insert(0, str(ROOT / "server"))
    import backup
    sys.path.remove(str(ROOT / "server"))
    text = "# Changelog\n\n## 1.2.1.0 — x\n\n- b\n\n## 1.2.0.0 — y\n\n- a\n\n## 1.1.9.0\n- old\n"
    assert [v["v"] for v in backup.changelog(text, "1.1.9.0", "1.2.1.0")] == ["1.2.1.0", "1.2.0.0"]
    assert [v["v"] for v in backup.changelog(text, "1.2.0.0", "1.2.0.0")] == []
    assert backup.changelog(text, "1.2.0.0", "")[0]["body"] == "- b"


def test_discovery_daily_songs_and_new_releases(client, tmp_path):
    import discovery
    import time as t
    store = client.mod.disc_store

    class A:
        @staticmethod
        def search_artists(name, n):
            return [{"id": 7, "name": name}]

    class D:
        @staticmethod
        def mix(aid):
            return [{"title": "First Song", "uploader": "Artiste Été"}, {"title": "Own Song", "uploader": "Me Myself"},
                    {"title": "New One", "uploader": "Other Star"}, {"title": "Second", "uploader": "Other Star"}]
    have = {discovery.song_key("First Song", "Artiste Été, Guest")}
    d = discovery.daily(store, ["Me Myself"], have, "2026-11-22", api=(A, D))
    assert sorted(s["title"] for s in d["songs"]) == ["New One", "Second"] and d["songs"][0]["because"] == "Me Myself"
    assert discovery.daily(store, ["Me Myself"], have, "2026-11-22", api=None)["songs"] == d["songs"]  # kept all day

    today = t.strftime("%Y-%m-%d")
    rel = discovery.Releases(store)
    rel._run([{"id": 7, "name": "Star"}], get=lambda path: {"data": [
        {"id": 1, "title": "Fresh", "record_type": "single", "release_date": today},
        {"id": 2, "title": "Old", "record_type": "album", "release_date": "2001-01-01"}]})
    v = rel.view()
    assert [i["title"] for i in v["items"]] == ["Fresh"] and v["items"][0]["new"] and v["checked"]
    rel.seen()
    assert not rel.view()["items"][0]["new"]
    assert rel.check([{"id": 7, "name": "Star"}])["items"]  # checked recently: not again
    f = client.post("/api/follow", headers=client.h, json={"id": 7, "name": "Star"}).get_json()["follows"]
    assert f == [{"id": 7, "name": "Star"}]
    assert client.post("/api/follow", headers=client.h, json={"name": "Star", "on": False}).get_json()["follows"] == []


def test_rescan_uses_cache_and_sees_changes(client, tmp_path):
    music = Path(client.mod.settings.data["folders"][0])
    _song(music / "New One.mp3")
    client.mod.index.scan([str(music)])
    assert "New One" in _tracks(client)
    (music / "New One.mp3").unlink()
    client.mod.index.scan([str(music)])
    assert "New One" not in _tracks(client)


def test_folders_must_exist(client, tmp_path):
    r = client.post("/api/folders", headers=client.h, json={"folders": [str(tmp_path / "nope")]})
    assert r.status_code == 404


def test_browse_lists_subfolders(client):
    music = Path(client.mod.settings.data["folders"][0])
    roots = client.get("/api/browse", headers=client.h).get_json()
    assert roots["folders"] and roots["parent"] is None
    d = client.get("/api/browse", headers=client.h, query_string={"path": str(music)}).get_json()
    assert [f["name"] for f in d["folders"]] == ["Album A"] and d["parent"] == str(music.parent)
    assert client.get("/api/browse", headers=client.h, query_string={"path": str(music / "nope")}).status_code == 404


def test_app_mode_keeps_token_out_of_the_page(client):
    client.mod.CONFIG["token_in_page"] = False
    try:
        assert client.mod.CONFIG["token"] not in client.get("/", headers={"Host": "127.0.0.1:5091"}).get_data(as_text=True)
    finally:
        client.mod.CONFIG["token_in_page"] = True


def test_lyrics_sync_only_takes_checked_lyrics(monkeypatch):
    sys.path[:0] = [str(ROOT / "server"), str(ROOT / "musicflow" / "core")]
    import lyrics
    import lyrics_sync
    synced = "[00:01.00]Hello\n[03:15.00]End"
    good = {"trackName": "Blinding Lights", "artistName": "The Weeknd", "duration": 200, "syncedLyrics": synced, "plainLyrics": "Hello\nEnd"}
    answers = {"get": None, "search": []}
    monkeypatch.setattr(lyrics, "_get", lambda url: answers["get" if "/get?" in url else "search"])

    answers["get"] = good
    assert lyrics_sync.find("Blinding Lights (Remastered)", "The Weeknd, Guest", 201)["synced"] == synced
    # Wrong song, wrong artist, other length, no synced lyrics, timings past the end: refused.
    for bad in ({"trackName": "Save Your Tears"}, {"artistName": "Someone Else"}, {"duration": 260},
                {"syncedLyrics": ""}, {"syncedLyrics": "[00:01.00]a\n[04:00.00]b"}):
        answers["get"] = dict(good, **bad)
        assert lyrics_sync.find("Blinding Lights", "The Weeknd", 200) is None, bad
    answers["get"], answers["search"] = None, [dict(good, duration=150), good]
    assert lyrics_sync.find("Blinding Lights", "The Weeknd", 199)
    for p in (str(ROOT / "server"), str(ROOT / "musicflow" / "core")):
        sys.path.remove(p)


def test_lyrics_sync_replaces_the_old_lyrics(client, monkeypatch):
    import time
    import lyrics_sync
    new = {"synced": "[00:00.20]New words", "plain": "New words"}
    monkeypatch.setattr(lyrics_sync, "find", lambda title, artist, length: new if title == "First Song" else None)
    assert client.post("/api/lyrics-sync", json={}, headers=client.h).status_code == 200
    for _ in range(100):
        st = client.get("/api/lyrics-sync", headers=client.h).get_json()
        if not st["running"]:
            break
        time.sleep(0.05)
    assert (st["total"], st["updated"], st["not_found"]) == (2, 1, 1)
    tid = next(t["id"] for t in client.get("/api/tracks", headers=client.h).get_json()["tracks"] if t["title"] == "First Song")
    got = client.get(f"/api/lyrics/{tid}", headers=client.h).get_json()
    assert got["synced"] == new["synced"]
    path = next(t["path"] for t in client.mod.index.all() if t["id"] == tid)
    assert Path(path).with_suffix(".lrc").read_text(encoding="utf-8") == new["synced"]


def test_delete_song_removes_the_file_and_its_lyrics(client, tmp_path):
    t = _tracks(client)["First Song"]
    f = Path(t["path"])
    assert t["size_bytes"] > 0
    r = client.delete(f"/api/tracks/{t['id']}", headers=client.h)
    assert r.status_code == 200
    assert not f.exists() and not f.with_suffix(".lrc").exists()
    assert "First Song" not in _tracks(client)
    assert client.delete(f"/api/tracks/{t['id']}", headers=client.h).status_code == 404


def test_album_fix_finds_the_checked_album(monkeypatch):
    import album_fix
    import artists
    hits = {"data": [
        {"id": 1, "title": "Papaoutai", "duration": 232, "artist": {"name": "Pomme"}, "album": {"title": "Other"}},
        {"id": 2, "title": "Papaoutai", "duration": 300, "artist": {"name": "Stromae"}, "album": {"title": "Live"}},
        {"id": 3, "title": "Papaoutai", "duration": 232, "artist": {"name": "Stromae"}, "album": {"title": "Best of hits"}},
        {"id": 4, "title": "Papaoutai", "duration": 233, "artist": {"name": "Stromae"}, "album": {"title": "Racine carrée"}}]}
    track = {"track_position": 2, "release_date": "2013-08-16", "artist": {"name": "Stromae"}, "album": {"title": "Racine carrée"}}
    monkeypatch.setattr(artists, "_get", lambda p: hits if p.startswith("/search") else track)
    assert album_fix.find("Papaoutai (feat. X)", "Stromae", 232, "") == {
        "album": "Racine carrée", "album_artist": "Stromae", "track_info": "2", "year": "2013", "cover": ""}
    assert album_fix.find("Papaoutai", "Stromae", 232, "Racine Carrée") == {}
    assert album_fix.find("Papaoutai", "Angèle", 232, "") is None
    hits["data"][3]["album"]["cover_xl"] = "https://e-cdns-images.dzcdn.net/racine.jpg"
    assert album_fix.find("Papaoutai", "Stromae", 232, "Racine Carrée", want_cover=True) == {"cover": "https://e-cdns-images.dzcdn.net/racine.jpg"}


def test_playlist_songs_get_their_own_cover(monkeypatch):
    import importer
    import mf_bridge
    calls = []

    def call(path, payload=None, method="POST"):
        calls.append(path)
        if path == "track-covers":
            return 200, {"covers": {"spotify:track:a": "https://i.scdn.co/a"}}
        return 200, {"covers": {"1": "https://i.scdn.co/b"}}
    monkeypatch.setattr(mf_bridge, "call", call)
    pl = "https://i.scdn.co/playlist"
    items = [{"title": "A", "artist": "X", "cover": pl, "uri": "spotify:track:a"},
             {"title": "B", "artist": "Y", "cover": pl, "uri": "spotify:track:b"},
             {"title": "C", "artist": "Z", "cover": "https://i.scdn.co/c", "uri": ""}]
    importer._own_covers(items, "https://open.spotify.com/playlist/xyz")
    assert [i["cover"] for i in items] == ["https://i.scdn.co/a", "https://i.scdn.co/b", "https://i.scdn.co/c"]
    album = [{"title": "A", "artist": "X", "cover": pl, "uri": ""}, {"title": "B", "artist": "X", "cover": pl, "uri": ""}]
    calls.clear()
    importer._own_covers(album, "https://open.spotify.com/album/xyz")
    assert not calls and album[0]["cover"] == pl


def test_edit_song_info_and_details(client):
    t = _tracks(client)["First Song"]
    r = client.post("/api/tags", headers=client.h, json={"ids": [t["id"]], "fields": {
        "title": "Premier", "artist": "Nouveau", "album": "Court", "album_artist": "Nouveau", "year": "2020", "genre": "Pop", "track_no": "5"}})
    assert r.status_code == 200 and r.get_json()["done"] == 1
    e = _tracks(client)["Premier"]
    assert (e["artist"], e["album"], e["album_artist"], e["year"], e["genre"], e["track_no"]) == ("Nouveau", "Court", "Nouveau", "2020", "Pop", 5)
    assert e["id"] == t["id"] and e["cover"]
    assert client.post("/api/tags", headers=client.h, json={"ids": [t["id"]], "fields": {"title": " "}}).status_code == 400
    d = client.get(f"/api/tracks/{t['id']}/details", headers=client.h).get_json()
    assert d["file"] == "01 First.mp3" and d["format"] == "mp3" and d["sample_rate"] and d["bitrate"]
    assert d["tags"]["album"] == "Court" and d["cover"]["mime"] == "image/png" and d["lyrics"] == "synced (.lrc)"


def test_shorten_album_names():
    import album_fix
    assert album_fix.shorten("Titanic (Original Motion Picture Soundtrack)") == "Titanic"
    assert album_fix.shorten("Les Misérables - Bande originale du film") == "Les Misérables"
    assert album_fix.shorten("21 [Deluxe Edition] (Remastered)") == "21"
    assert album_fix.shorten("Racine carrée") == "Racine carrée"
    assert album_fix.shorten("(What's the Story) Morning Glory?") == "(What's the Story) Morning Glory?"


def test_album_match_compares_the_track_list(monkeypatch):
    import album_fix
    import artists
    albums = {"data": [{"id": 9, "title": "Encanto (Original Motion Picture Soundtrack)"}, {"id": 8, "title": "Encanto (Karaoke)"}]}
    full = {9: {"title": "Encanto (Original Motion Picture Soundtrack)", "artist": {"name": "Various Artists"}, "release_date": "2021-11-19",
                "cover_xl": "https://e-cdns-images.dzcdn.net/x.jpg", "genres": {"data": [{"name": "Films/Games"}]}, "nb_tracks": 3,
                "tracks": {"data": [{"title": "The Family Madrigal", "duration": 205}, {"title": "We Don't Talk About Bruno", "duration": 216},
                                    {"title": "Surface Pressure", "duration": 182}]}},
            8: {"title": "Encanto (Karaoke)", "nb_tracks": 1, "tracks": {"data": [{"title": "Waiting on a Miracle (Karaoke)", "duration": 200}]}}}
    monkeypatch.setattr(artists, "_get", lambda p: albums if p.startswith("/search") else full[int(p.split("/")[2])])
    local = [{"id": "a", "title": "We Dont Talk About Bruno (From \"Encanto\")", "length_s": 215, "album": "Encanto (Original Motion Picture Soundtrack)", "artist": "Carolina Gaitán"},
             {"id": "b", "title": "Surface Pressure", "length_s": 183, "album": "Encanto (Original Motion Picture Soundtrack)", "artist": "Jessica Darrow"}]
    best = album_fix.match_album(local)[0]
    assert best["id"] == 9 and best["matched"] == 2 and album_fix.sure(local, best)
    assert best["tracks"]["a"]["track_info"] == "2" and best["tracks"]["b"]["track_info"] == "3" and best["year"] == "2021"


def test_browse_online_categories(client, monkeypatch):
    """Browse online: the genres (without "All") and playlists, then the songs of one category, kept an hour."""
    import types
    calls = []
    song = {"title": "Hit", "uploader": "Singer", "album": "Best", "duration": "3:00"}
    fake = types.SimpleNamespace(
        genres=lambda: [{"id": 0, "name": "All", "image": ""}, {"id": 98, "name": "Classical", "image": "c.jpg"}],
        popular_playlists=lambda n: [{"id": 7, "song_title": "Top hits", "cover_art": "", "nb": 50}],
        top=lambda n: calls.append("top") or [song],
        genre=lambda gid, n: calls.append(gid) or [dict(song, title="Sonata")])
    monkeypatch.setitem(sys.modules, "discover", fake)
    client.mod._BROWSE_CACHE.clear()
    d = client.get("/api/online/browse", headers=client.h).get_json()
    assert [g["name"] for g in d["genres"]] == ["Classical"] and d["playlists"][0]["id"] == 7
    assert client.get("/api/online/category?kind=popular", headers=client.h).get_json()["tracks"][0]["title"] == "Hit"
    assert client.get("/api/online/category?kind=genre&id=98", headers=client.h).get_json()["tracks"][0]["title"] == "Sonata"
    client.get("/api/online/category?kind=genre&id=98", headers=client.h)
    assert calls == ["top", 98]
    assert client.get("/api/online/category?kind=genre&id=x", headers=client.h).status_code == 400


def test_play_a_song_online(client, monkeypatch):
    """A song that is not downloaded plays online: its best version is found, then the player goes to its stream."""
    import mf_bridge
    import mfp_server
    calls = []

    def call(path, payload=None, method="POST"):
        calls.append((path, payload))
        if path == "resolve-track":
            return 200, {"result": {"url": "https://www.youtube.com/watch?v=abc"}}
        return 200, {"stream_url": "https://rr1.googlevideo.com/videoplayback?x=1"}
    monkeypatch.setattr(mf_bridge, "call", call)
    mfp_server._STREAMS.clear()
    r = client.get("/api/online/stream?title=Hit&artist=Singer&duration=3:00", headers=client.h)
    assert r.status_code == 302 and r.headers["Location"] == "https://rr1.googlevideo.com/videoplayback?x=1"
    assert calls[0] == ("resolve-track", {"query": "Hit Singer", "title": "Hit", "artist": "Singer", "duration": "3:00"})
    assert client.get("/api/online/stream?title=Hit&artist=Singer", headers=client.h).status_code == 302 and len(calls) == 2
    r = client.get("/api/online/stream?url=https://www.youtube.com/watch?v=zzz", headers=client.h)
    assert r.status_code == 302 and calls[-1] == ("stream-url", {"url": "https://www.youtube.com/watch?v=zzz"})
    assert client.get("/api/online/stream", headers=client.h).status_code == 400


def test_songs_of_the_phone_show_on_the_page(client, tmp_path):
    """The page is told that songs arrived (it stayed empty until Tunedrift was opened again)."""
    beat = lambda: client.post("/api/remote/pc", json={}, headers=client.h).get_json()["sync"]
    before = beat()
    song = tmp_path / "Phone Artist - Phone Song.mp3"
    _song(song)
    r = client.put("/api/sync/upload?name=Phone%20Artist%20-%20Phone%20Song.mp3", data=song.read_bytes(),
                   environ_overrides={"td.pair": True})
    assert r.status_code == 200 and r.get_json()["id"] in {t["id"] for t in _tracks(client).values()}
    after = beat()
    assert after["songs"] == before["songs"] + 1 and after["changes"] > before["changes"]
    assert beat() == after


def test_song_received_while_the_folders_are_read_is_kept(client, tmp_path):
    index, music = client.mod.index, tmp_path / "Music"
    files = index._files

    def slow(folders):
        yield from list(files(folders))
        late = music / "Late Artist - Late Song.mp3"
        _song(late)
        index.add_file(late)
    index._files = slow
    index.scan([str(music)])
    assert "Late Artist - Late Song.mp3" in {Path(t["path"]).name for t in index.all()}
