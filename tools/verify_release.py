"""Check an OppoPods distribution APK with Android SDK Build Tools and DEX definitions."""
import argparse
import hashlib
import json
import re
import struct
import subprocess
from pathlib import Path
from zipfile import ZipFile

from hyperos_compat import inspect_apk, PACKAGES

HERE = Path(__file__).resolve().parent
APP = "moe.chenxy.oppopods."
ENTRY = APP + "hook.HookEntry"
COMPONENTS = {APP + name for name in (
    "OppoPodsApp", "MainActivity", "PopupActivity", "ui.popup.ConnectionPopupActivity",
    "ui.popup.ConnectionPopupReceiver", "artwork.PodArtworkConnectionReceiver",
    "utils.CameraShutterReceiver", "artwork.PodArtworkDownloadService", "artwork.PodImageProvider")}
PARCELS = {APP + name for name in (
    "utils.miuiStrongToast.data.BatteryParams", "utils.miuiStrongToast.data.PodParams",
    "artwork.ui.ArtworkSelection")}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def inspect_payload(apk):
    with ZipFile(apk) as z:
        names = set(z.namelist())
        require(len(names) == len(z.infolist()) and z.testzip() is None, "Invalid ZIP")
        forbidden = [n for n in names if n == "assets/xposed_init" or
                     n.lower().endswith((".jks", ".p12", ".pfx", ".keystore", ".dpapi", ".tsv",
                                         "mapping.txt", "local.properties")) or n.startswith("virtual/")]
        require(not forbidden, f"Unwanted entries {forbidden}")
        for filename in ("device_models", "eq_mode_names", "eq_mode_names.en",
                         "heymelody_app_whitelist", "official_color_catalog"):
            document = json.loads(z.read("assets/" + filename + ".json"))
            require(document, filename)
            if filename == "official_color_catalog":
                require("sourceInventory" not in document, "Private catalog path in APK")
            if filename == "heymelody_app_whitelist":
                require("mail" not in document, "Unused vendor email in APK")

        def metadata(name):
            return z.read("META-INF/xposed/" + name).decode().splitlines()

        require(metadata("java_init.list") == [ENTRY], "Unexpected Java entry")
        require(sorted(metadata("scope.list")) == sorted(PACKAGES), "Wrong Xposed scope")
        require(set(metadata("module.prop")) == {"minApiVersion=101", "targetApiVersion=101",
                                                 "staticScope=true"}, "Wrong module properties")
        libs = sorted(n for n in names if n.endswith(".so"))
        require(libs and all(n.startswith("lib/arm64-v8a/") for n in libs), "Wrong ABI")
        for name in libs:
            elf = z.read(name)
            require(elf[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<H", elf, 18)[0] == 183,
                    f"Expected ELF64 ARM64 in {name}")
            offset = struct.unpack_from("<Q", elf, 32)[0]
            size, count = struct.unpack_from("<HH", elf, 54)
            headers = [struct.unpack_from("<II6Q", elf, offset + size*i) for i in range(count)]
            loads = [h for h in headers if h[0] == 1]
            require(loads and all(h[7] >= 16384 and (h[2]-h[3]) % 16384 == 0 for h in loads),
                    f"ELF alignment below 16 KiB in {name}")

    wanted = COMPONENTS | PARCELS | {ENTRY}
    found = inspect_apk(apk, lambda name: name in wanted or
                        name.startswith(("io.github.libxposed.api.", APP + "virtual.", "org.junit.")))
    require(set(found) == wanted, f"Unexpected DEX class set {wanted ^ set(found)}")
    parent, methods = found[ENTRY]
    require(parent == "io.github.libxposed.api.XposedModule" and "<init>()V" in methods and
            "onPackageLoaded(Lio/github/libxposed/api/XposedModuleInterface$PackageLoadedParam;)V"
            in methods, "Xposed entry is not loadable")
    for name in PARCELS:
        require("static CREATOR:Landroid/os/Parcelable$Creator;" in found[name][1], name)
    return libs


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--code", type=int, required=True)
    args = parser.parse_args()

    def run(name, *params):
        cmd = [args.build_tools / name, *params, args.apk]
        return subprocess.check_output(cmd, encoding="utf-8", errors="replace")

    pin = (HERE / "release-cert.sha256").read_text().strip()
    result = run("apksigner", "verify", "--verbose", "--print-certs")
    require(re.findall(r"Signer #\d+ certificate SHA-256 digest: (\w+)", result) == [pin],
            "Unexpected signing certificate")
    require(re.search(r"^Verified using v3 scheme .*: true$", result, re.M), "Missing v3")
    run("zipalign", "-c", "-P", "16", "4")
    manifest = run("aapt2", "dump", "badging")
    expected = (f"package: name='{APP[:-1]}' versionCode='{args.code}' versionName='{args.version}'",
                "targetSdkVersion:'36'", "native-code: 'arm64-v8a'")
    require(all(x in manifest for x in expected) and
            re.search(r"^(?:minSdkVersion|sdkVersion):'35'$", manifest, re.M), "Wrong manifest")
    require("application-debuggable" not in manifest and "application-testOnly" not in manifest,
            "Debug or test APK")
    manifest_tree = run("aapt2", "dump", "xmltree", "--file", "AndroidManifest.xml")
    require(re.search(r":allowBackup\(0x[0-9a-f]+\)=false\b", manifest_tree),
            "Android Auto Backup must be disabled")
    require(re.search(r":dataExtractionRules\(0x[0-9a-f]+\)=@0x[0-9a-f]+\b", manifest_tree),
            "Data extraction rules are missing")
    libs = inspect_payload(args.apk)
    print(json.dumps(dict(version=args.version, code=args.code, certificate=pin, libraries=libs,
                          entry=ENTRY, scopes=PACKAGES, bytes=args.apk.stat().st_size,
                          sha256=hashlib.sha256(args.apk.read_bytes()).hexdigest()), indent=2))


if __name__ == "__main__":
    main()
