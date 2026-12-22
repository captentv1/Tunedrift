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

C = cover(300000); open("c.jpg", "wb").write(C)
import shutil
T = ["-metadata", "title=X", "-metadata", "artist=Marino", "-metadata", "album=Lab"]
def mk(name, *a):
    r = run("ffmpeg", "-y", "-v", "error", *a, name); print(name, r.returncode, r.stderr[:300])
src = ["-f", "lavfi", "-i", "anoisesrc=d=120:c=pink:a=0.3"]
def t(n): return ["-metadata", "title=" + n, "-metadata", "artist=Marino", "-metadata", "album=Lab"]
mk("v01-plain.m4a", *src, "-c:a", "aac", *t("v01"), "-movflags", "+faststart")
mk("v02-frag.m4a", *src, "-c:a", "aac", *t("v02"), "-movflags", "frag_keyframe+empty_moov+default_base_moof")
mk("v03-dash.m4a", *src, "-c:a", "aac", *t("v03"), "-movflags", "+dash+global_sidx", "-frag_duration", "10000000")
mk("v04-webm.webm", "-i", "s.webm", "-c", "copy", *t("v04"))
mk("v05-opusinmp4.m4a", "-i", "s.webm", "-c", "copy", *t("v05"), "-f", "mp4")
mk("v06.flac", *src, "-c:a", "flac", *t("v06"))
mk("v07.mp3", *src, "-c:a", "libmp3lame", *t("v07"))
mk("v08.wav", *src, "-c:a", "pcm_s16le", *t("v08"))
mk("v09-alac.m4a", *src, "-c:a", "alac", *t("v09"))
opus("v10", 300 * 1024); os.rename("v10.opus", "v10-o.opus")
shutil.copy("v10-o.opus", "v11-opusas.m4a"); shutil.copy("v04-webm.webm", "v12-webmas.opus"); shutil.copy("v04-webm.webm", "v13-webmas.m4a"); shutil.copy("v03-dash.m4a", "v14-m4aas.opus")
for n, f in [("v15-cut.opus", "v10-o.opus"), ("v16-cut.m4a", "v01-plain.m4a"), ("v17-cutdash.m4a", "v03-dash.m4a"), ("v18-cut.flac", "v06.flac")]:
    d = open(f, "rb").read(); open(n, "wb").write(d[:len(d) * 6 // 10])
d = open("v10-o.opus", "rb").read(); open("v19-headonly.opus", "wb").write(d[:460000])
for f in sorted(x for x in os.listdir(".") if x.startswith("v") and x[1:3].isdigit()): adb("push", f, "/sdcard/Music/Lab/")
adb("shell", "content", "call", "--method", "scan_volume", "--uri", "content://media", "--arg", "external_primary")
time.sleep(10); print("VARIANTS\n" + rows())
# What the tag library does inside the music folder: a new file, the old one renamed .old, swapped, .old deleted.
adb("shell", "mkdir -p /data/local/tmp/l"); adb("push", "v10-o.opus", "/data/local/tmp/l/a.opus"); adb("push", "v07.mp3", "/data/local/tmp/l/a.mp3")
for i in range(8):
    e = "mp3" if i % 2 else "opus"
    adb("shell", f"cd /sdcard/Music/Lab; cp /data/local/tmp/l/a.{e} swap{i}.{e}")
time.sleep(5); print("SWAP before\n" + "\n".join(l for l in rows().splitlines() if "swap" in l))
for i in range(8):
    e = "mp3" if i % 2 else "opus"
    if i < 4: adb("shell", f"cd /sdcard/Music/Lab; cp /data/local/tmp/l/a.{e} swap{i}tmp.{e}; mv swap{i}.{e} swap{i}.{e}.old; mv swap{i}tmp.{e} swap{i}.{e}; rm swap{i}.{e}.old")
    else: adb("shell", f"cd /sdcard/Music/Lab; rm swap{i}.{e}; cp /data/local/tmp/l/a.{e} swap{i}.{e}")
time.sleep(6); print("SWAP after (0-3 renamed, 4-7 deleted then written)\n" + "\n".join(l for l in rows().splitlines() if "swap" in l) + "\n(end)")
