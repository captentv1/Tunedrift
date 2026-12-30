"""Tunedrift on a computer opens in its own window (3.0), like an app, not in a browser tab.

The window is the page of the player, shown by Windows' own web view (WebView2, the engine of Edge, already on
Windows 10 and 11) through pywebview. Its storage is kept between runs (the page keeps a few choices there). When the
window can't open (no pywebview, no WebView2), the player opens in the browser as before.
"""
from __future__ import annotations

import sys
from pathlib import Path


def available() -> bool:
    """A window can be opened here (the Windows app; from source, only on Windows with pywebview installed)."""
    if sys.platform != "win32":
        return False
    try:
        import webview  # noqa: F401
        return True
    except Exception:
        return False


def check() -> int:
    """For the build check of the exe: pywebview and its Windows engine load. 0 when they do."""
    try:
        import webview  # noqa: F401
        from webview.platforms import winforms  # noqa: F401
        return 0
    except Exception as e:  # pragma: no cover - Windows only
        print(f"window check failed: {e!r}")
        return 1


SPLASH = """<!doctype html><meta charset="utf-8"><title>Tunedrift</title><style>
html,body{height:100%;margin:0;background:#101014;color:#eee;font:16px "Segoe UI",sans-serif}
body{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px}
b{font-size:30px}p{margin:0;color:#9a9aa8;max-width:560px;text-align:center}</style><b>Tunedrift</b><p>TEXT</p>"""


def open_app(boot, data_dir: Path, on_show, started: float) -> bool:
    """Shows the window at once, loads the player behind it (`boot` gives its address), then shows the player.
    Waits until the window is closed. False if no window could be opened."""
    import html
    import time
    try:
        import webview
        webview.settings["ALLOW_DOWNLOADS"] = True
        webview.settings["OPEN_EXTERNAL_LINKS_IN_BROWSER"] = True
        w = webview.create_window("Tunedrift", html=SPLASH.replace("TEXT", "Opening…"), width=1280, height=820, min_size=(900, 600),
                                  background_color="#101014", text_select=True)
        w.events.shown += lambda: print(f"Tunedrift: window after {time.time() - started:.1f} s")

        def front():
            w.restore()
            w.show()

        def run():
            on_show(front)
            try:
                url = boot()
            except BaseException as e:  # also sys.exit() while loading
                print(f"Tunedrift: could not start: {e!r}")
                w.events.loaded.wait(20)
                w.load_html(SPLASH.replace("TEXT", "Tunedrift could not start: " + html.escape(str(e) or type(e).__name__)))
                return
            w.events.loaded.wait(20)  # its first page, or the two would cross
            w.load_url(url)
        store = data_dir / "window"
        store.mkdir(parents=True, exist_ok=True)
        webview.start(run, private_mode=False, storage_path=str(store))
        return True
    except Exception as e:
        print(f"Tunedrift: no window ({e!r}), opening the browser")
        return False


def open_window(url: str, data_dir: Path) -> bool:
    """Shows the player in its own window and waits until it is closed. False if no window could be opened."""
    try:
        import webview
    except Exception:
        return False
    try:
        webview.settings["ALLOW_DOWNLOADS"] = True
        webview.settings["OPEN_EXTERNAL_LINKS_IN_BROWSER"] = True
        webview.create_window("Tunedrift", url, width=1280, height=820, min_size=(900, 600),
                              background_color="#101014", text_select=True)
        store = data_dir / "window"
        store.mkdir(parents=True, exist_ok=True)
        webview.start(private_mode=False, storage_path=str(store))
        return True
    except Exception as e:
        print(f"Tunedrift: no window ({e!r}), opening the browser")
        return False
