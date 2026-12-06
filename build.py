#!/usr/bin/env python3
"""Build Butler Home with the stock Android SDK and JDK."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent
DEFAULT_ID = "dev.butlerhome.launcher"
ANDROID = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", ANDROID)


def package_id(value):
    if not isinstance(value, str) or not re.fullmatch(r"[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*)+", value):
        raise ValueError("Expected a dotted Android package name")
    return value


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def stage_sources(profile, java, manifest_file):
    """Prepare Kotlin and the manifest for a configured application identity."""
    app = package_id(profile.get("applicationId", DEFAULT_ID))
    companion = profile.get("companionPackage", "")
    manifest = ET.parse(ROOT / "AndroidManifest.xml")
    root = manifest.getroot()
    root.set("package", app)
    if companion:
        package_id(companion)
        for permission in ("android.permission.ACCESS_COARSE_LOCATION", companion + ".permission.LAUNCHER_ACTIONS"):
            root.insert(1, ET.Element("uses-permission", {f"{{{ANDROID}}}name": permission}))
        ET.SubElement(root.find("queries"), "package", {f"{{{ANDROID}}}name": companion})
    manifest.write(manifest_file, encoding="utf-8")
    java.mkdir(parents=True, exist_ok=True)
    # Retain component names (including the Home activity and scheduled job)
    # for installations whose original namespace differs from the default.
    for source in (ROOT / "src").rglob("*.kt"):
        text = source.read_text().replace("package " + DEFAULT_ID + "\n", "package " + app + "\n", 1)
        text = text.replace("import " + DEFAULT_ID + ".", "import " + app + ".")
        (java / source.name).write_text(text)
    (java / "CompanionConfig.kt").write_text(
        f"package {app}\n\ninternal object CompanionConfig {{\n"
        f"    const val PACKAGE = {json.dumps(companion)}\n"
        f"    const val ENABLED = {'true' if companion else 'false'}\n}}\n"
    )


def build(profile, platform, tools, work, output):
    java = work / "java"
    classes = work / "classes"
    dex = work / "dex"
    classes.mkdir()
    dex.mkdir()
    stage_sources(profile, java, work / "AndroidManifest.xml")
    archive = work / "resources.zip"
    apk = work / "base.apk"
    run(tools / "aapt2", "compile", "--dir", ROOT / "res", "-o", archive)
    run(tools / "aapt2", "link", "-o", apk, "-I", platform, "--manifest", work / "AndroidManifest.xml", "--java", java, archive)
    compile_sources = runpy.run_path(str(ROOT / "kotlin_build.py"))["compile_sources"]
    runtime = compile_sources(java.rglob("*.*"), classes, [platform])
    run(tools / "d8", "--min-api", "30", "--lib", platform, "--output", dex,
        *runtime, *sorted(classes.rglob("*.class")))
    with zipfile.ZipFile(apk, "a", compression=zipfile.ZIP_DEFLATED) as bundle:
        for file in sorted(dex.glob("*.dex")):
            bundle.write(file, file.name)
    run(tools / "zipalign", "-f", "4", apk, output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--profile", type=Path, help="Local JSON build settings")
    parser.add_argument("--out", type=Path, default=ROOT / "build/butler-home-unsigned.apk")
    parser.add_argument("--sdk", type=Path, default=os.environ.get("ANDROID_HOME"))
    parser.add_argument("--platform-jar", type=Path)
    parser.add_argument("--build-tools", type=Path)
    args = parser.parse_args()
    if not args.sdk and not (args.platform_jar and args.build_tools):
        parser.error("Set ANDROID_HOME or pass --sdk")
    platform = args.platform_jar or args.sdk / "platforms/android-36/android.jar"
    tools = args.build_tools or args.sdk / "build-tools/36.0.0"
    profile = json.loads(args.profile.read_text()) if args.profile else {}
    if not isinstance(profile, dict) or set(profile) - {"applicationId", "companionPackage"}:
        parser.error("Unknown profile setting")
    output = args.out.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        work = Path(tmp)
        build(profile, platform, tools, work, work / "aligned.apk")
        (work / "aligned.apk").replace(output)


if __name__ == "__main__":
    main()
