"""Temporary experiment: which covers in .opus files make Android lose the length of the song, and deletes that leave an entry."""
import base64, os, random, struct, subprocess, time
def run(*a, **k): return subprocess.run(a, capture_output=True, text=True, errors="replace", **k)
def adb(*a): r = run("adb", *a); return r.stdout + r.stderr
def cover(n):
    head = b"\xff\xd8\xff\xe0\x00\x10JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00"
    random.seed(n); return head + bytes(random.randrange(0, 255) for _ in range(n - len(head) - 2)) + b"\xff\xd9"
def opus(name, n):
    args = ["ffmpeg", "-y", "-v", "error", "-i", "s.webm"]
    if n:
        c = cover(n); m = b"image/jpeg"
        b = struct.pack(">II", 3, len(m)) + m + struct.pack(">IIIIII", 0, 1000, 1000, 24, 0, len(c)) + c
        open("meta.txt", "w").write(";FFMETADATA1\ntitle=" + name + "\nartist=Marino\nalbum=Lab\nMETADATA_BLOCK_PICTURE=" + base64.b64encode(b).decode().replace("=", "\\=") + "\n")
        args += ["-i", "meta.txt", "-map", "0:a", "-map_metadata", "1"]
    r = run(*args, "-c", "copy", name + ".opus"); print(name, r.returncode, r.stderr[:200], os.path.getsize(name + ".opus"))
run("ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "anoisesrc=d=120:c=pink:a=0.3", "-ac", "2", "-c:a", "libopus", "-b:a", "130k", "s.webm")
adb("wait-for-device"); adb("shell", "mkdir", "-p", "/sdcard/Music/Lab")
def rows():
    return adb("shell", "content", "query", "--uri", "content://media/external/audio/media", "--projection", "_id:_display_name:title:album:duration:_size:mime_type:is_pending", "--where", "\"_data like '%Music/Lab%'\"")
sizes = [0, 100, 300, 500, 600, 700, 760, 780, 800, 900, 1000, 1500, 3000]
for k in sizes:
    opus(f"c{k:04d}", k * 1024); adb("push", f"c{k:04d}.opus", "/sdcard/Music/Lab/")
adb("shell", "content", "call", "--method", "scan_volume", "--uri", "content://media", "--arg", "external_primary")
time.sleep(8); print("COVER SIZES\n" + rows())
# A file written then deleted at once (what the tag writer did inside the music folder).
adb("shell", "mkdir -p /data/local/tmp/l"); adb("push", "c0300.opus", "/data/local/tmp/l/a.opus")
for i, wait in enumerate(["0", "0.02", "0.05", "0.1", "0.2", "0.4"] * 3):
    adb("shell", f"cp /data/local/tmp/l/a.opus /sdcard/Music/Lab/ghost{i}.opus; sleep {wait}; rm /sdcard/Music/Lab/ghost{i}.opus")
time.sleep(6); print("GHOSTS\n" + "\n".join(l for l in rows().splitlines() if "ghost" in l) + "\n(end)")
print(adb("shell", "ls", "-la", "/sdcard/Music/Lab"))
