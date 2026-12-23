"""Compare staged binaries to the Maven Central baseline, independently of API dumps."""
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

baseline, candidate, version, klib = sys.argv[1:]


def artifact(repo, release, module, suffix):
    return Path(repo, "io/github/asadullah012", module, release, f"{module}-{release}.{suffix}")


def android(aar):
    with TemporaryDirectory() as work, ZipFile(aar) as archive:
        jar = archive.extract("classes.jar", work)
        with ZipFile(jar) as classes:
            names = [path[:-6].replace("/", ".") for path in classes.namelist()
                     if path.startswith("io/github/asadullah012/foliate/") and path.endswith(".class")]
        dump = subprocess.check_output(["javap", "-protected", "-s", "-classpath", jar, *names], text=True)
    api = set()
    owner = None
    for line in dump.splitlines():
        if line.endswith("{"):
            owner = None
            match = re.match(r"public .*?(?:class|interface) ([^ <]+)", line)
            if match:
                name = match[1]
                # Kotlin internal platform bindings and compiler-generated helpers aren't API.
                if not re.search(r"\.internal\.|\.ui\.(AndroidEpubBridge|FoliateEnginePathHandler|PlatformEpubWebView)|"
                                 r"\.ComposableSingletons\$|\$(?:\d|WhenMappings|\$|[a-z])", name):
                    owner = name
                    api.add(line)
        elif owner and line.startswith(("  public ", "  protected ")):
            declaration = line.strip()
        elif owner and line.strip().startswith("descriptor:") and " access$" not in declaration:
            api.add(f"{owner} {declaration} {line.strip()}")
    if not api:
        raise SystemExit(f"No declarations in {aar}")
    return api


def native(path):
    dump = subprocess.check_output([klib, "dump-abi", str(path)], text=True)
    signatures = {line.strip() for line in dump.splitlines() if " // " in line}
    if not signatures:
        raise SystemExit(f"No declarations in {path}")
    return signatures


for library in ("core", "compose"):
    for platform in ("android", "iosarm64", "iossimulatorarm64"):
        module = f"foliate-kmp-{library}-{platform}"
        read, extension = (android, "aar") if platform == "android" else (native, "klib")
        old = read(artifact(baseline, "0.1.0-beta01", module, extension))
        new = read(artifact(candidate, version, module, extension))
        if library == "compose" and not any("ReaderTopBar(" in entry for entry in old):
            raise SystemExit(f"Missing legacy ReaderTopBar in {module}")
        if old - new:
            raise SystemExit(f"{module} removed or changed:\n" + "\n".join(sorted(old - new)))
        print(f"{module}: retained {len(old)} baseline declarations")
