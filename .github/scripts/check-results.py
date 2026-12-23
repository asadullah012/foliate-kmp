"""Reject missing/empty test suites and incomplete local Maven artifacts."""
import json
from pathlib import Path
import sys
from xml.etree import ElementTree
from zipfile import ZipFile


def check_tests(module, task):
    reports = Path(module, "build", "test-results", task)
    cases = [case for report in reports.glob("TEST-*.xml")
             for case in ElementTree.parse(report).iter("testcase")]
    if not cases or any(case.find(tag) is not None for case in cases
                        for tag in ("skipped", "failure", "error")):
        raise SystemExit(f"Missing, skipped or failed tests in {reports}")
    print(f"{module} {task} passed {len(cases)} tests")


def check_package(repo, version):
    group = Path(repo, "io/github/asadullah012")
    for module in ("foliate-kmp-core", "foliate-kmp-compose"):
        pom = group / module / version / f"{module}-{version}.pom"
        root = ElementTree.parse(pom)
        for tag in ("license", "developer"):
            if len(root.findall(f".//{{*}}{tag}")) != 1:
                raise SystemExit(f"Expected one {tag} in {pom}")
        metadata = json.loads(pom.with_suffix(".module").read_text())
        variants = metadata["variants"]
        targets = {v["available-at"]["module"] for v in variants if "available-at" in v}
        for suffix in ("android", "iosarm64", "iossimulatorarm64"):
            target = f"{module}-{suffix}"
            if target not in targets or not (group / target / version / f"{target}-{version}.module").is_file():
                raise SystemExit(f"Missing {target} variant for {version}")
        if module == "foliate-kmp-compose":
            core = [d for v in variants for d in v.get("dependencies", [])
                    if d["group"] == "io.github.asadullah012" and d["module"] == "foliate-kmp-core"]
            if not core or any(d["version"]["requires"] != version for d in core):
                raise SystemExit("Compose must depend on the matching core version")

    engine = Path("foliate-kmp-core/src/commonMain/composeResources/files/foliate")
    prefix = "composeResources/io.github.asadullah012.foliate.resources/files/foliate/"
    files = {"index.html", "tts.js", "THIRD-PARTY-NOTICES.md"}
    files.update(str(f.relative_to(engine)) for f in engine.rglob("*")
                 if f.is_file() and not f.name.startswith("."))
    for platform in ("android", "iosarm64", "iossimulatorarm64"):
        module = f"foliate-kmp-core-{platform}"
        android = platform == "android"
        suffix = ".aar" if android else "-kotlin_resources.kotlin_resources.zip"
        root = "assets/" + prefix if android else prefix
        required = {root + name for name in files}
        if android:
            required.add("proguard.txt")
        with ZipFile(group / module / version / f"{module}-{version}{suffix}") as archive:
            missing = required.difference(archive.namelist())
            if missing:
                raise SystemExit(f"Missing {platform} entries: {sorted(missing)}")
        print(f"Verified {module} {version}")


if len(sys.argv) == 1:
    for library in ("foliate-kmp-core", "foliate-kmp-compose"):
        for suite in ("testAndroidHostTest", "iosSimulatorArm64Test"):
            check_tests(library, suite)
else:
    check_package(*sys.argv[1:])
