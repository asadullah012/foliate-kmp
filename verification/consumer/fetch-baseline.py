"""Create a separate Maven repository containing the real beta01 publications."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys

VERSION = "0.1.0-beta01"
GROUP = "io/github/asadullah012"


def fetch(module, filename, digest=None):
    if Path(filename).name != filename or not filename.startswith(module + "-" + VERSION):
        raise ValueError(filename)
    relative = f"{GROUP}/{module}/{VERSION}/{filename}"
    target = Path(sys.argv[1]) / relative
    target.parent.mkdir(parents=True, exist_ok=True)
    data = subprocess.check_output([
        "curl", "-fsS", "--retry", "3", "--max-time", "90",
        f"https://repo.maven.apache.org/maven2/{relative}",
    ])
    if digest and hashlib.sha256(data).hexdigest() != digest:
        raise SystemExit(f"Unexpected checksum for {relative}")
    target.write_bytes(data)
    return data


for library in ("foliate-kmp-core", "foliate-kmp-compose"):
    for suffix in ("", "-android", "-iossimulatorarm64", "-iosarm64"):
        artifact = library + suffix
        stem = f"{artifact}-{VERSION}"
        fetch(artifact, stem + ".pom")
        metadata = json.loads(fetch(artifact, stem + ".module"))
        files = {entry["url"]: entry["sha256"] for variant in metadata["variants"]
                 for entry in variant.get("files", [])}
        for filename, checksum in files.items():
            if not filename.endswith("-sources.jar"):
                fetch(artifact, filename, checksum)
        print(f"Fetched {stem}", flush=True)
