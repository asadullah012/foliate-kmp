"""Inspect the final installable apps, including resources that came through Maven."""
from pathlib import Path
from zipfile import ZipFile

fixture = Path(__file__).resolve().parent
root = fixture.parents[1]
engine = root / "foliate-kmp-core/src/commonMain/composeResources/files/foliate"
prefix = "composeResources/io.github.asadullah012.foliate.resources/files/foliate/"
alice = (root / "sample/src/commonMain/composeResources/files/alice.epub").read_bytes()
resources = {prefix + str(f.relative_to(engine)): f.read_bytes()
             for f in engine.rglob("*") if f.is_file() and not f.name.startswith(".")}


def require(condition, message):
    if not condition:
        raise SystemExit(f"{module}: {message}")


for module in ("headless", "turnkey"):
    outputs = fixture / module / "build/outputs"
    reports = outputs / "mapping/release"
    mapping = (reports / "mapping.txt").read_text()
    rules = (reports / "configuration.txt").read_text()
    require("# compiler: R8" in mapping, "missing R8 marker")
    require("io.github.asadullah012.foliate.EpubReaderController -> " in mapping, "reader missing from mapping")
    require(("io.github.asadullah012.foliate.compose.ui.ReaderScreenKt" in mapping) == (module == "turnkey"),
            "unexpected Compose reader dependency")
    require("-keepclassmembers class io.github.asadullah012.foliate.model.**" in rules,
            "missing AAR consumer rules in merged R8 configuration")
    with ZipFile(outputs / f"apk/release/{module}-release.apk") as apk:
        require(apk.read("classes.dex").startswith(b"dex\n"), "invalid classes.dex")
        require(apk.read("assets/alice.epub") == alice, "wrong Android demo book")
        for name, content in resources.items():
            require(apk.read("assets/" + name) == content, f"wrong Android resource {name}")
    print(f"{module}: verified minified APK, merged rules and {len(resources)} engine files")
    app = outputs / f"simulator/{module}.app"
    require((app / "Reader").stat().st_size > 0, "missing simulator executable")
    require((app / "alice.epub").read_bytes() == alice, "wrong iOS demo book")
    for name, content in resources.items():
        require((app / "compose-resources" / name).read_bytes() == content, f"wrong iOS resource {name}")
    print(f"{module}: verified simulator app resources")
