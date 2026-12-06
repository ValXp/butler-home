# Building and testing Butler Home

## Prerequisites

On Linux or macOS, install:

- Python 3.8+
- JDK 17
- Kotlin 2.2.21 command-line compiler (`kotlinc` on `PATH`)
- Android SDK Platform 36 (`android-36`) and Build-Tools `36.0.0` (`ANDROID_HOME` set to your SDK directory)

The build runs fully offline once the SDK tools are installed.

## Release checks

GitHub Actions checks every push and pull request. It checks tracked Kotlin files with ktlint 1.8.0, checks braces and line length against the [Android Kotlin style guide](https://developer.android.com/kotlin/style-guide), and scans Git history for secrets with Gitleaks 8.30.1. To run the Kotlin checks locally, use JDK 17 or later and the ktlint 1.8.0 executable:

```sh
ktlint 'src/**/*.kt' 'tests/**/*.kt'
mkdir -p build/style
cp "$(command -v ktlint)" build/style/ktlint.jar
javac -proc:none -cp build/style/ktlint.jar -d build/style checks/KotlinStyle.java
git ls-files -z -- '*.kt' '*.kts' | xargs -0 java -cp build/style:build/style/ktlint.jar KotlinStyle
```

## Build & sign

Run the following commands from the project root:

```sh
python3 build.py
tools="$ANDROID_HOME/build-tools/36.0.0"

# First build only — keep this key and password for future updates.
keytool -genkeypair -alias home -keyalg EC -groupname secp256r1 -validity 10000 \
  -storetype PKCS12 -keystore ~/butler-home-release.p12

"$tools/apksigner" sign --ks ~/butler-home-release.p12 \
  --out build/butler-home.apk build/butler-home-unsigned.apk
"$tools/apksigner" verify --verbose build/butler-home.apk
```

## Install over USB

Enable USB debugging and run:

```sh
adb install -r build/butler-home.apk
```

Updates must keep the original application ID and signing key; a differently signed APK cannot update an existing install, and uninstalling a launcher clears its saved layout.

## Optional companion integration

The default build is completely standalone. A compatible companion app can open the notification shade on a downward swipe, refresh its visible energy widget, receive approximate location for its weather widget (with Android permission), and receive widget page-entry signals.

For a custom deployment, create `local/profile.json` (kept out of Git) and build with `python3 build.py --profile local/profile.json`:

```json
{"applicationId": "org.example.home", "companionPackage": "org.example.companion"}
```

The companion must implement the launcher receiver and widget contract in the source and share the same signing identity. Omit `--profile` for standalone builds.

## Tests

### Renderer test

```sh
mkdir -p build/test
kotlinc src/dev/butlerhome/launcher/BoxBlur.kt -d build/test
javac -cp build/test -d build/test tests/BoxBlurTest.java
kotlin -cp build/test dev.butlerhome.launcher.BoxBlurTest
```

### Settings round-trip test

Requires the Kotlin CLI, Android platform jar, and the Android JSON library (`libandroid-json-java` on Debian):

```sh
sdk="$ANDROID_HOME/platforms/android-36/android.jar"
json=/usr/share/java/com.android.json.jar
src=src/dev/butlerhome/launcher
mkdir -p build/test
kotlinc -classpath "$json:$sdk" \
  "$src/BoxBlur.kt" "$src/LensImage.kt" "$src/SampledLens.kt" \
  "$src/HomeSettings.kt" "$src/HomeStore.kt" "$src/SettingsBackup.kt" "$src/RestoredWidgets.kt" \
  tests/SettingsBackupTest.kt -d build/test/settings.jar
kotlin -classpath "build/test/settings.jar:$json:$sdk" dev.butlerhome.launcher.SettingsBackupTestKt
```

### Gesture instrumentation tests

Build and sign the separate test fixture package, then run on an unlocked device with a configuration-free widget available:

```sh
python3 tests/build_widget_scroll_fixture.py
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign --ks /path/to/test-key.p12 build/widget-scroll-test.apk
adb install -r build/widget-scroll-test.apk
adb shell am instrument -w dev.butlerhome.scrollfixture/.WidgetScrollInstrumentation
adb shell am instrument -w dev.butlerhome.scrollfixture/.ShortcutInstrumentation
adb shell appwidget grantbind --package dev.butlerhome.scrollfixture
adb shell am instrument -w dev.butlerhome.scrollfixture/.WidgetEditingInstrumentation
adb shell appwidget revokebind --package dev.butlerhome.scrollfixture
```
