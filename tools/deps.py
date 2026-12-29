"""Fetch only the locked WebSocket transport dependencies for Android."""
import hashlib
from pathlib import Path
import urllib.request
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "build" / "vendor"
PINS = {
    "org/java-websocket/Java-WebSocket/1.6.0/Java-WebSocket-1.6.0.jar":
        "eae29213e4f16515639c28957200f011b3967fffcada1962cf0255d24919c22f",
    "org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar":
        "7b751d952061954d5abfed7181c1f645d336091b679891591d63329c622eb832",
    "org/slf4j/slf4j-nop/2.0.17/slf4j-nop-2.0.17.jar":
        "3716f83649ec66161a2edefd4f49df34d1dd1c51cdcf941996c6987260f0a829",
}

def test(content, expected):
    return hashlib.sha256(content).hexdigest() == expected

def prepare():
    OUT.mkdir(parents=True, exist_ok=True)
    for artifact, digest in PINS.items():
        dest = OUT / Path(artifact).name
        if not dest.is_file() or not test(dest.read_bytes(), digest):
            with urllib.request.urlopen("https://repo.maven.apache.org/maven2/" + artifact, timeout=30) as reply:
                content = reply.read(1_000_000)
            if not test(content, digest):
                raise ValueError(f"{artifact} failed its SHA-256 check")
            dest.write_bytes(content)
        print(dest)

if __name__ == "__main__":
    prepare()
