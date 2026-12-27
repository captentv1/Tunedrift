"""Rule of the version numbers (Dorra, 27 Dec 2026): a.b.c.d, each part from 0 to 9. After 9, the part on its left goes
up: 3.9.9.9 is followed by 4.0.0.0, never 3.10.0.0. The build stops here when a version breaks it."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def test_each_part_is_a_single_digit():
    version = re.search(r'^VERSION = "(.*)"', (ROOT / "server" / "mfp_server.py").read_text(encoding="utf-8"), re.M).group(1)
    assert re.fullmatch(r"\d\.\d\.\d\.\d", version), f"{version}: after 9, raise the part on the left (3.9.9.9, then 4.0.0.0)"
    assert f"## {version} " in (ROOT / "CHANGELOG.md").read_text(encoding="utf-8"), f"{version} is not in CHANGELOG.md"
