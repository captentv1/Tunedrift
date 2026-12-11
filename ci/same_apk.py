"""
The APK given to the phones is the tested one without its x86_64 part (only the test emulator uses it). Checks that
nothing else differs: same code, same resources, same version. Run after the Android build:

    python3 ci/same_apk.py MusicFlowPlay-test.apk MusicFlowPlay.apk
"""
import sys
import zipfile


def entries(path: str) -> dict:
    with zipfile.ZipFile(path) as z:
        # The signature files change with the content, and x86_64 is the part removed on purpose.
        return {i.filename: i.CRC for i in z.infolist()
                if not i.filename.startswith(("META-INF/", "lib/x86_64/"))}


def main(tested: str, published: str) -> None:
    a, b = entries(tested), entries(published)
    diff = sorted(k for k in a.keys() | b.keys() if a.get(k) != b.get(k))
    if diff:
        print("SAME APK: the published APK differs from the tested one in: " + ", ".join(diff[:20]))
        sys.exit(1)
    with zipfile.ZipFile(published) as z:
        if any(n.startswith("lib/x86_64/") for n in z.namelist()):
            print("SAME APK: the published APK still has its x86_64 part")
            sys.exit(1)
    print(f"SAME APK: ok ({len(a)} files identical, x86_64 part removed)")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
