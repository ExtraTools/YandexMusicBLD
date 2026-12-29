"""Read the PNGs in a single adb connection. Do not unpack paths or links."""
from pathlib import Path
import re
import sys
import tarfile


def read(directory, names, source):
    pending = set(names)
    if len(pending) != len(names) or not all(re.fullmatch(r"[A-Za-z0-9-]+", n) for n in pending):
        raise ValueError("invalid or duplicate frame name")
    with tarfile.open(fileobj=source, mode="r|*") as archive:
        for entry in archive:
            path = re.fullmatch(r"files/qa-([A-Za-z0-9-]+)\.png", entry.name)
            if not (path and path[1] in pending and entry.isfile() and 0 < entry.size <= 16 * 1024 * 1024):
                raise ValueError("unexpected frame")
            data = archive.extractfile(entry).read()
            if not data.startswith(b"\x89PNG\r\n\x1a\n") or not data.endswith(b"IEND\xaeB" + b"\x60\x82"):
                raise ValueError("incomplete PNG")
            name = path[1]
            tmp = directory / (name + ".tmp")
            tmp.write_bytes(data)
            tmp.replace(directory / (name + ".png"))
            pending.remove(name)
    if pending:
        raise ValueError("missing frames " + str(sorted(pending)))


if __name__ == "__main__":
    read(Path(sys.argv[1]), sys.argv[2:], sys.stdin.buffer)
