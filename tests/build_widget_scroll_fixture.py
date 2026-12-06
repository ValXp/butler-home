"""Build the widget gesture test APK with the launcher's standard build options."""
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "dev.butlerhome.scrollfixture"
ANDROID = "{http://schemas.android.com/apk/res/android}"


def main():
    with tempfile.TemporaryDirectory() as directory:
        fixture = Path(directory)
        shutil.copytree(ROOT / "src", fixture / "src")
        shutil.copyfile(ROOT / "tests/WidgetScrollInstrumentation.kt",
                        fixture / "src/WidgetScrollInstrumentation.kt")
        shutil.copyfile(ROOT / "tests/WidgetEditingInstrumentation.kt",
                        fixture / "src/WidgetEditingInstrumentation.kt")
        (fixture / "res").symlink_to(ROOT / "res", target_is_directory=True)
        for name in ("build.py", "kotlin_build.py"):
            shutil.copyfile(ROOT / name, fixture / name)
        manifest = ET.parse(ROOT / "AndroidManifest.xml")
        ET.SubElement(manifest.getroot(), "instrumentation", {
            ANDROID + "name": ".WidgetScrollInstrumentation",
            ANDROID + "targetPackage": PACKAGE,
        })
        ET.SubElement(manifest.getroot(), "instrumentation", {
            ANDROID + "name": ".WidgetEditingInstrumentation",
            ANDROID + "targetPackage": PACKAGE,
        })
        manifest.write(fixture / "AndroidManifest.xml", encoding="utf-8")
        profile = fixture / "profile.json"
        profile.write_text(json.dumps({"applicationId": PACKAGE}))
        subprocess.run([sys.executable, str(fixture / "build.py"), "--out",
                        str(ROOT / "build/widget-scroll-test.apk"), *sys.argv[1:],
                        "--profile", str(profile)], check=True)


if __name__ == "__main__":
    main()
