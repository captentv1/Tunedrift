"""Phone ↔ computer, paired once with a QR code.

The computer shows a QR code (Your phone › Sync with your phone). The phone scans it with its camera: Tunedrift opens
and remembers the computer. From then on, each time both are on the same Wi-Fi, the phone brings the two together by
itself: favorites, ratings and playlists (made by hand), and the songs: the computer's songs the phone does not have
are copied to the phone, and the phone's songs the computer does not have are sent here (into “From your phone”).
Nothing is ever deleted on either side.

The player itself stays closed to the Wi-Fi: a second, small server (port PAIR_PORT) is opened only while the sync is
on, it answers only to the sync's own addresses, and only with the pairing key (renewed on demand)."""
from __future__ import annotations

import io
import os
import re
import secrets
import shutil
import threading
from pathlib import Path

PAIR_PORT = 5092
# The only addresses the phone reaches: songs and their covers, the collections, and the sync itself.
ALLOWED = re.compile(r"^/$|^/api/(tracks|collections|favorites|ratings|playlists(/[\w-]+)?|audio/[\w-]+|cover/[\w-]+|sync/(hello|upload)|remote/(pc|phone)(/order)?)$")
AUDIO_EXT = {".mp3", ".flac", ".m4a", ".mp4", ".opus", ".ogg", ".wav", ".webm", ".aac"}
FROM_PHONE = "From your phone"
MAX_SONG = 1024 ** 3  # 1 GB: bigger is not a song


class Pairing:
    def __init__(self, settings, app, lan_address):
        self.settings, self.app, self.lan_address = settings, app, lan_address
        self.server = None
        self.lock = threading.Lock()
        self.error = ""

    # ---- settings
    @property
    def conf(self) -> dict:
        # On by itself (3.3.1): the phone syncs without anything to start on the computer.
        return self.settings.data.setdefault("pair", {"on": True, "token": ""})

    def token(self) -> str:
        c = self.conf
        if not c.get("token"):
            c["token"] = secrets.token_urlsafe(18)
            self.settings.save()
        return c["token"]

    def link(self) -> str:
        return f"http://{self.lan_address()}:{PAIR_PORT}/?t={self.token()}"

    def state(self) -> dict:
        on = bool(self.conf.get("on")) and self.server is not None
        out = {"on": on, "error": self.error}
        if on:
            link = self.link()
            out.update(link=link, qr=qr_svg(link))
        return out

    # ---- the small server of the Wi-Fi
    def wsgi(self, environ, start_response):
        from urllib.parse import parse_qs
        import hmac
        import ipaddress
        path = environ.get("PATH_INFO", "")
        try:  # only devices of the local network (the Wi-Fi), never the internet
            peer = ipaddress.ip_address((environ.get("REMOTE_ADDR") or "").split("%")[0])
            local = peer.is_private or peer.is_link_local or peer.is_loopback
        except ValueError:
            local = False
        if not local:
            start_response("403 Forbidden", [("Content-Type", "text/plain")])
            return [b"Forbidden"]
        given = environ.get("HTTP_X_MFP_TOKEN") or (parse_qs(environ.get("QUERY_STRING", "")).get("t") or [""])[0]
        if not ALLOWED.match(path) or not hmac.compare_digest(given, self.token()):
            start_response("403 Forbidden", [("Content-Type", "text/plain")])
            return [b"Forbidden"]
        if path in ("", "/"):
            # The page the phone's camera opens: one button opens Tunedrift on the phone, which remembers this computer.
            body = PAGE.replace("{open}", "tunedrift://pair?l=" + _quote(self.link())).encode()
            start_response("200 OK", [("Content-Type", "text/html; charset=utf-8"), ("Content-Length", str(len(body)))])
            return [body]
        environ["td.pair"] = True
        return self.app(environ, start_response)

    def set(self, on: bool, renew: bool = False) -> dict:
        with self.lock:
            if renew:
                self.conf["token"] = ""
            self.conf["on"] = bool(on)
            self.settings.save()
            self._stop()
            if on:
                self._start()
        return self.state()

    def start_if_on(self):
        if self.conf.get("on"):
            with self.lock:
                self._start()

    def _start(self):
        from werkzeug.serving import make_server
        self.error = ""
        try:
            self.server = make_server("0.0.0.0", PAIR_PORT, self.wsgi, threaded=True)
            self.server.socket.set_inheritable(False)
        except OSError as exc:
            self.server = None
            self.error = f"The sync could not open port {PAIR_PORT} ({exc})."
            return
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def _stop(self):
        if self.server:
            try:
                self.server.shutdown()
                self.server.server_close()
            except Exception:
                pass
            self.server = None


def _quote(s: str) -> str:
    from urllib.parse import quote
    return quote(s, safe="")


def qr_svg(text: str) -> str:
    """The QR code as a picture (SVG), or "" when the segno package is missing."""
    try:
        import segno
    except ImportError:
        return ""
    buf = io.BytesIO()
    # omitsize: a viewBox instead of a fixed size, so the page can resize it. With a fixed size, the page cut its right and
    # bottom parts off, and no phone could read it (3.2 to 3.9.4). border=4: the margin that cameras need.
    segno.make(text, error="m").save(buf, kind="svg", omitsize=True, border=4, dark="#000", light="#fff", xmldecl=False, svgns=True)
    return buf.getvalue().decode()


def free_bytes(folder: Path) -> int:
    folder = Path(folder)
    while not folder.exists() and folder.parent != folder:  # not made yet: its disk (it was said to be full)
        folder = folder.parent
    try:
        return shutil.disk_usage(folder).free
    except OSError:
        return 0


def safe_file_name(name: str) -> str:
    stem, ext = os.path.splitext(os.path.basename(name or ""))
    stem = re.sub(r'[\\/:*?"<>|\x00-\x1f]', " ", stem).strip(" .")[:120] or "Song"
    ext = ext.lower() if ext.lower() in AUDIO_EXT else ""
    return stem + ext


def save_upload(stream, folder: Path, name: str, size: int) -> Path | None:
    """Writes a song sent by the phone into [folder]/From your phone. Returns the file, or None when the name is not
    a song. A file already there with the same size is kept as it is (sent twice: written once)."""
    fname = safe_file_name(name)
    if not fname.endswith(tuple(AUDIO_EXT)) or size > MAX_SONG:
        return None
    dest = folder / FROM_PHONE
    dest.mkdir(parents=True, exist_ok=True)
    f = dest / fname
    if f.is_file() and size and f.stat().st_size == size:
        return f
    n = 1
    while f.exists():
        f = dest / f"{Path(fname).stem} ({n}){Path(fname).suffix}"
        n += 1
    tmp = f.with_name(f.name + ".part")
    got = 0
    try:
        with open(tmp, "wb") as out:
            while True:
                chunk = stream.read(256 * 1024)
                if not chunk:
                    break
                out.write(chunk)
                got += len(chunk)
                if got > MAX_SONG:
                    raise OSError("Too big for a song.")
        if size and got != size:
            raise OSError("The song was not received whole.")
        tmp.replace(f)
    finally:
        if tmp.exists():
            tmp.unlink()
    return f


PAGE = """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>Sync with the computer · Tunedrift</title><style>
body{margin:0;font-family:system-ui,sans-serif;background:#140f26;color:#f3eefe}main{max-width:520px;margin:0 auto;padding:28px 18px}
h1{font-size:22px}p{color:#b7acd6;line-height:1.45}
a{display:block;text-align:center;padding:15px;border-radius:14px;background:linear-gradient(90deg,#8b5cf6,#ec4899);color:#fff;font-weight:700;text-decoration:none;margin:22px 0}
</style></head><body><main><h1>Sync this phone with the computer</h1>
<p>Tap the button: Tunedrift opens and remembers this computer. Then, each time the phone and the computer are on the same Wi-Fi,
your playlists, favorites and songs are put together on both sides, by themselves.</p>
<a href="{open}">Open in Tunedrift</a>
<p>No button? Install Tunedrift 3.1 or newer on the phone, then scan the code again.</p></main></body></html>"""


def _items(items) -> list[dict]:
    """The songs of a "stream" order (played from the other device as they play): their address and info only."""
    out = []
    for x in (items if isinstance(items, list) else [])[:300]:
        if isinstance(x, dict) and re.match(r"^https?://", str(x.get("url") or "")):
            out.append({k: str(x.get(k) or "")[:500] for k in ("url", "cover", "title", "artist", "album")} | {"dur": int(x.get("dur") or 0)})
    return out


class Remote:
    """Control the other device, as with Spotify Connect: each side (the player page of this computer, the phone app)
    tells what it plays every few seconds and picks up the orders the other side left for it (play, pause, next…).
    Kept in memory only."""
    SIDES = ("pc", "phone")
    ACTIONS = {"toggle", "play", "pause", "next", "prev", "seek", "vol", "song", "stream"}

    def __init__(self):
        self.lock = threading.Lock()
        self.now = {s: {} for s in self.SIDES}
        self.seen = {s: 0.0 for s in self.SIDES}
        self.orders = {s: [] for s in self.SIDES}

    def beat(self, side: str, state: dict) -> dict:
        import time
        other = "phone" if side == "pc" else "pc"
        keep = ("title", "artist", "album", "playing", "pos", "dur", "vol", "list")
        with self.lock:
            self.now[side] = {k: state.get(k) for k in keep if k in state}
            self.seen[side] = time.time()
            orders, self.orders[side] = self.orders[side], []
            age = time.time() - self.seen[other] if self.seen[other] else None
            return {"orders": orders, "other": dict(self.now[other], age=age) if age is not None and age < 20 else None}

    def order(self, side: str, o: dict) -> bool:
        if side not in self.SIDES or o.get("a") not in self.ACTIONS:
            return False
        o = {k: o[k] for k in ("a", "ms", "v", "i", "title", "artist") if k in o} | (
            {"items": _items(o.get("items"))} if o.get("a") == "stream" else {})
        if o.get("a") == "stream" and not o["items"]:
            return False
        with self.lock:
            self.orders[side] = (self.orders[side] + [o])[-10:]
        return True
