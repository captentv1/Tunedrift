"""
Guard for the library's database (playlists, favorites, play counts): it must never change without a migration that
keeps the data. Run after the Android build:

    python3 ci/db_guard.py android/app/build/generated android/app/db-schema.txt

Room gives each shape of the database a fingerprint (its "identity hash"). android/app/db-schema.txt keeps one line
per version: "<version> <fingerprint>". The build stops when
  - the shape changed but the version did not (Room would refuse to open the base on the phones), or
  - the version went up without its line in db-schema.txt and its Migration(old, new) in Db.kt, or
  - Db.kt asks Room to wipe the base when it cannot migrate (fallbackToDestructiveMigration).
"""
import pathlib
import re
import sys


def fail(msg: str) -> None:
    print("DB GUARD: " + msg)
    sys.exit(1)


def main(generated: str, record: str) -> None:
    root = pathlib.Path(__file__).resolve().parent.parent
    db_kt = (root / "android/app/src/main/java/com/musicflow/play/data/Db.kt").read_text(encoding="utf-8")
    if "fallbackToDestructiveMigration" in db_kt:
        fail("Db.kt wipes the base when it cannot migrate (fallbackToDestructiveMigration): every playlist, favorite "
             "and play count would be lost. Write a Migration instead.")
    m = re.search(r"@Database\((?:.|\n)*?version\s*=\s*(\d+)", db_kt)
    if not m:
        fail("version of the base not found in Db.kt")
    version = int(m.group(1))

    impls = sorted(pathlib.Path(generated).rglob("TdDatabase_Impl.*"))
    if not impls:
        fail(f"TdDatabase_Impl not found under {generated} (build the app first)")
    text = impls[0].read_text(encoding="utf-8")
    h = re.search(r'Room\w*(?:Delegate|Helper)\w*\([^"]*?"([0-9a-f]{32})"', text) or re.search(r'"([0-9a-f]{32})"', text)
    if not h:
        fail(f"fingerprint not found in {impls[0]}")
    fingerprint = h.group(1)

    known = {}
    path = pathlib.Path(record)
    for line in path.read_text(encoding="utf-8").splitlines() if path.exists() else []:
        parts = line.split("#")[0].split()
        if len(parts) == 2:
            known[int(parts[0])] = parts[1]

    print(f"DB GUARD: version {version}, fingerprint {fingerprint}")
    if version in known:
        if known[version] != fingerprint:
            fail(f"the tables changed but the version is still {version}. Put version = {version + 1} in Db.kt, "
                 f"add a Migration({version}, {version + 1}) that keeps the data, and the line "
                 f"'{version + 1} {fingerprint}' in {record}.")
        print("DB GUARD: ok, the base did not change")
        return
    if known and version != max(known) + 1:
        fail(f"version {version} does not follow the last known one ({max(known)}).")
    if known and not re.search(rf"Migration\(\s*{version - 1}\s*,\s*{version}\s*\)", db_kt):
        fail(f"version {version} has no Migration({version - 1}, {version}) in Db.kt: the phones would not open the base.")
    fail(f"new version {version} of the base: add the line '{version} {fingerprint}' to {record}.")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        fail("usage: db_guard.py <generated sources folder> <db-schema.txt>")
    main(sys.argv[1], sys.argv[2])
