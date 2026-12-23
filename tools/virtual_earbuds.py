"""Run the radio-free catalogue sweep and recorded protocol replay. Requires only Python 3.10+ and the project build tools."""
from pathlib import Path
import argparse
import json
import os
import shutil
from contextlib import contextmanager
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
REPORT = Path("app/build/reports/virtual-earbuds")
FILES = ("index.html", "results.json", "results.csv", "replay.html", "replay.json", "controls.html", "controls.json")
TEST = "moe.chenxy.oppopods.virtual.*Test"


def publish(work: Path, code: int) -> int:
    src = work / REPORT
    if not all((src / name).is_file() for name in FILES):
        print("No complete report was generated. Previous reports are unchanged.")
        return code or 1
    data = json.loads((src / "results.json").read_text(encoding="utf-8"))
    rows = data["models"]
    passed = sum(row["ok"] for row in rows)
    failed = passed != len(rows) or code != 0
    target = ROOT / "outputs" / ("virtual-earbuds-failed" if failed else "virtual-earbuds")
    target.mkdir(parents=True, exist_ok=True)
    for name in FILES:
        shutil.copyfile(src / name, target / name)
    print(f"Passed {passed}/{len(rows)} models, {sum(len(r['versions']) for r in rows)} firmware scenarios.")
    engines = [r["engine"] for r in rows if "engine" in r]
    print(f"Engine: {len(engines)} SPP profiles, {sum(e['recorded'] for e in engines)} recorded profiles, "
          f"{sum(r.get('requests', 0) for r in rows)} virtual requests.")
    print(f"Accepted writes: {sum(e['sampleWrites'] for e in engines)} sample-based, "
          f"{sum(e['generatedWrites'] for e in engines)} config-only. Rejected: {sum(e['denied'] for e in engines)}.")
    replay = json.loads((src / "replay.json").read_text(encoding="utf-8"))
    print(f"Replay: {sum(len(r['events']) for r in replay)} frames, "
          f"{sum(r['responses'] for r in replay)} replies, {sum(r['notices'] for r in replay)} notifications.")
    controls = json.loads((src / "controls.json").read_text(encoding="utf-8"))
    print(f"Controls: {sum(len(r['events']) for r in controls)} frames, "
          f"{sum(r['writes'] for r in controls)} writes, {sum(r['rejected'] for r in controls)} expected refusals.")
    print(target / "index.html")
    print(target / "replay.html")
    print(target / "controls.html")
    return code or int(failed)


def export_sources(work: Path):
    # Include untracked sources on the shared disk. Never export APKs, local.properties or signing files.
    items = [ROOT / f for f in ("settings.gradle.kts", "build.gradle.kts", "gradle.properties", "gradlew",
                                "app/build.gradle.kts", "app/proguard-rules.pro", "melody-core/build.gradle.kts")]
    for folder in ("app/src", "melody-core/src", "gradle"):
        items.extend(p for p in (ROOT / folder).rglob("*") if p.is_file()
                     and p.name != "gradle-daemon-jvm.properties")
    for src in items:
        dest = work / src.relative_to(ROOT)
        dest.parent.mkdir(parents=True, exist_ok=True)
        content = src.read_bytes()
        if src.name == "gradlew" or src.suffix in {".kt", ".java", ".kts", ".xml", ".properties", ".tsv", ".html"}:
            content = content.replace(b"\r\n", b"\n")
        dest.write_bytes(content)


@contextmanager
def wsl_workspace(cmd, cwd, distro):
    # WSL owns the entire temporary directory lifetime. Windows rmtree over the
    # WSL network share can lose entries with generated Kotlin class names.
    keeper = """
import sys, tempfile
with tempfile.TemporaryDirectory(dir='/tmp', prefix='oppopods-virtual-') as path:
    print(path, flush=True)
    sys.stdin.readline()
"""
    with subprocess.Popen(cmd + ["python3", "-c", keeper], cwd=cwd, text=True,
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
        path = proc.stdout.readline().strip()
        if not path.startswith("/tmp/oppopods-virtual-") or "/" in path[5:] or "\\" in path:
            raise RuntimeError("WSL failed to create a temporary workspace")
        try:
            yield Path(f"//wsl.localhost/{distro}{path}")
        finally:
            proc.stdin.close()
            if proc.wait():
                raise RuntimeError("WSL could not clean up its temporary workspace")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--native", action="store_true", help="Use the project's native Gradle/JDK configuration")
    parser.add_argument("--distro", default="Ubuntu-24.04", help="Windows WSL distro with JDK 22 and Android SDK")
    args = parser.parse_args()
    task = [":app:testDebugUnitTest", "--tests", TEST, "--rerun", "--max-workers=2", "--console=plain"]
    if args.native or os.name != "nt":
        # Make it impossible to publish stale reports after a compile error.
        paths = [ROOT / REPORT / name for name in FILES]
        stamps = {p: p.stat().st_mtime_ns for p in paths if p.exists()}
        wrapper = [str(ROOT / "gradlew.bat")] if os.name == "nt" else ["bash", "gradlew"]
        result = subprocess.run(wrapper + task, cwd=ROOT)
        if any(not p.exists() or p.stat().st_mtime_ns == stamps.get(p) for p in paths):
            print("No fresh report generated.")
            return result.returncode or 1
        return publish(ROOT, result.returncode)

    cmd = ["wsl.exe", "-d", args.distro, "--exec"]
    cwd = tempfile.gettempdir()
    with wsl_workspace(cmd, cwd, args.distro) as work:
        export_sources(work)
        script = """
set -eu
cd "/tmp/$1"
shift
export ANDROID_HOME=/opt/androidsdk
for jdk in "$HOME"/.gradle/jdks/*-22-*/bin/java /usr/lib/jvm/*22*/bin/java; do
    if [ -x "$jdk" ]; then export JAVA_HOME="${jdk%/bin/java}"; break; fi
done
exec bash gradlew --offline "$@"
"""
        result = subprocess.run(cmd + ["bash", "-c", script, "lab", work.name] + task, cwd=cwd)
        return publish(work, result.returncode)


if __name__ == "__main__":
    raise SystemExit(main())
