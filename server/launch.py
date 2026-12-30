"""How Tunedrift.exe starts on Windows (3.9.4): the window first, everything else after.

Before, the whole player and its download code were loaded before anything was shown, so on a busy computer nothing
happened for minutes; people clicked again, and every click started one more Tunedrift. Now:
- this file loads almost nothing, and a second click only brings the window already open to the front;
- the window opens at once with "Opening…", and the player is loaded behind it.
"""
from __future__ import annotations

import sys
import threading
import time

T0 = time.time()
_ONE = "Local\\TunedriftApp"
_SHOW = "Local\\TunedriftShow"
_SETUP = "TunedriftSetup"  # SetupMutex of the installer (installer/tunedrift.iss)
_handles = []  # kept open as long as Tunedrift runs


def _kernel():
    import ctypes
    from ctypes import wintypes
    k = ctypes.WinDLL("kernel32", use_last_error=True)
    for name in ("CreateMutexW", "OpenMutexW", "CreateEventW", "OpenEventW"):
        getattr(k, name).restype = wintypes.HANDLE
    k.CreateMutexW.argtypes = [ctypes.c_void_p, wintypes.BOOL, wintypes.LPCWSTR]
    k.OpenMutexW.argtypes = k.OpenEventW.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.LPCWSTR]
    k.CreateEventW.argtypes = [ctypes.c_void_p, wintypes.BOOL, wintypes.BOOL, wintypes.LPCWSTR]
    k.SetEvent.argtypes = k.CloseHandle.argtypes = [wintypes.HANDLE]
    k.WaitForSingleObject.argtypes = [wintypes.HANDLE, wintypes.DWORD]
    return ctypes, k


def updating() -> bool:
    """The installer is replacing Tunedrift's files: it is asked to open Tunedrift when it is done."""
    _, k = _kernel()
    h = k.OpenMutexW(0x00100000, False, _SETUP)
    if not h:
        return False
    k.CloseHandle(h)
    import paths
    try:
        (paths.data_dir() / "reopen").touch()
    except OSError:
        pass
    return True


def first() -> bool:
    """True for the first Tunedrift. A later one asks the first to come to the front, and ends."""
    ctypes, k = _kernel()
    _handles.append(k.CreateMutexW(None, False, _ONE))
    if ctypes.get_last_error() != 183:  # ERROR_ALREADY_EXISTS
        _handles.append(k.CreateEventW(None, False, False, _SHOW))
        return True
    try:
        ctypes.windll.user32.AllowSetForegroundWindow(-1)
    except Exception:
        pass
    h = k.OpenEventW(0x0002, False, _SHOW)
    if h:
        k.SetEvent(h)
    return False


def on_show(do) -> None:
    """Calls `do` each time Tunedrift is opened again while it is running."""
    _, k = _kernel()

    def run():
        while k.WaitForSingleObject(_handles[1], 0xFFFFFFFF) == 0:
            try:
                do()
            except Exception as e:
                print(f"window: {e!r}")
    threading.Thread(target=run, daemon=True).start()


def main() -> None:
    argv = sys.argv[1:]
    after_setup = "--after-setup" in argv  # opened by the installer itself, which is still ending
    argv = [a for a in argv if a != "--after-setup"]
    if sys.platform != "win32" or argv:
        import mfp_server
        return mfp_server.main(argv)
    if (not after_setup and updating()) or not first():
        return None
    import paths
    paths.log_to_file()
    import window

    def boot() -> str:
        import mfp_server
        url = mfp_server.open_server()
        print(f"Tunedrift: ready after {time.time() - T0:.1f} s")
        return url
    if window.open_app(boot, paths.data_dir(), on_show, T0):
        srv = sys.modules.get("mfp_server")
        if srv and hasattr(srv, "quit_app"):
            srv.quit_app()
        import os
        os._exit(0)  # closed before the player was loaded
    import mfp_server  # no window here (no WebView2): in the browser, as before
    return mfp_server.main(["--browser"])


if __name__ == "__main__":
    main()
