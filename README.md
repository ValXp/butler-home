# Butler Home

An Android 11+ home screen with an alphabetical app drawer, a customizable dock,
widgets and widget stacks, and optional rotating wallpaper. Swipe left for apps, right for
widgets, and hold empty space to edit. On a tall widget page, swipe up or down
on an ordinary widget or in the space around a stack. Swipe inside a list to
scroll its contents, or inside a stack to switch widgets. Your dock starts empty. No account or
internet connection is required.

## Arrange apps

Hold an app in the drawer until the home screen appears. Keep holding and drop it
on a home cell or into the dock. Hold a shortcut to move it between the two or
slide it along the dock to change its position. Drop between dock icons to insert
an app, or onto an icon on either surface to create a folder. Tap a folder on the
dock or home screen to expand it from its icon. Swipe
through pages of nine apps. Tap the title to rename the folder or tap outside
to close it. Hold an app to reorder it, pause at an edge to change pages, or
drag outside the folder to move it to the home screen or dock. Tap a minus
badge to remove a shortcut and **Done** to finish. The app stays available in the drawer.

Widgets use their own backgrounds. Grouped launcher controls share one glass
surface, with plain buttons inside.

## Arrange widgets

On the widget page, hold an empty spot or a widget, then tap **+ Widget**.
Edit mode leaves the wallpaper clear. Items still snap into place and a target appears during a drag. Each choice adds a separate widget. Drag its lower-right corner to resize it,
or tap the corner to choose an exact size. Hold the middle of a widget and
drop it on another to stack them. The stack takes the destination widget’s size.

Tap a stack while editing and choose **Edit stack**. Hold a widget name to
drag it up or down in the list, onto another stack, or onto open space. The
arrow beside a name also moves that widget to the first free spot. Tap **Done**
to finish. The minus button removes a widget or a whole stack after confirmation.

## Install or switch back

On your phone, download the signed APK from the [latest release](https://github.com/ValXp/butler-home/releases/latest).
Open it and, if Android asks, allow that browser or file manager to install the
app. Open Butler Home, hold empty space, and select **⋯ → Use as home**.
To switch back, choose your previous launcher under **Settings → Apps →
Default apps → Home app**. The exact wording varies by phone.

## Adjust the glass

Hold empty space and open **⋯ → Liquid Glass**. Move the slider toward **Clear**
for a more transparent lens, or toward **Tinted** for softer wallpaper and more
contrast behind text and icons. Changes appear as you drag. The dock, folders,
drawer and other glass surfaces share the setting. Wallpaper refraction uses
your configured wallpaper folder on Android 13 and newer.

Settings backups save the slider position. Earlier backups use their tint
strength, or their frost setting if they predate the tint control.

## Back up or restore your home screen

Hold empty space, tap **⋯ → Export settings**, and choose where to save the
JSON file. To restore it, tap **⋯ → Import settings**, select the file and
confirm. The home screen refreshes after the import.

The file includes folders and their names and members, dock order and size, hidden apps, pinned icons, widget
positions and stacks (including names, order, selected widget and sizing),
glass settings, wallpaper folder and rotation schedule, and whether Home has
shown the weather permission prompt. The wallpaper interval is fixed at 30
minutes. The file contains app names as Android component identifiers and
the selected folder and image addresses. It does not include the photos.

Android manages widget bindings, provider-specific configuration, the default
launcher role, and location and folder access. On a new installation, tap a
restored widget to reconnect it and complete any setup its app requires.
Choose the wallpaper folder again if Android asks for access.

## Release checks

GitHub Actions checks every push and pull request. It checks tracked Kotlin
files with ktlint 1.8.0, checks braces and line length against the
[Android Kotlin style guide](https://developer.android.com/kotlin/style-guide),
and scans Git history for secrets with Gitleaks 8.30.1. To run the Kotlin
checks locally, use JDK 17 or later and the ktlint 1.8.0 executable.

```sh
ktlint 'src/**/*.kt' 'tests/**/*.kt'
mkdir -p build/style
cp "$(command -v ktlint)" build/style/ktlint.jar
javac -proc:none -cp build/style/ktlint.jar -d build/style checks/KotlinStyle.java
git ls-files -z -- '*.kt' '*.kts' | xargs -0 java -cp build/style:build/style/ktlint.jar KotlinStyle
```

## Build

On Linux or macOS, install Python 3.8+, JDK 17, the Kotlin 2.2.21 command-line compiler, Android SDK Platform 36, and
Android SDK Build-Tools 36.0.0. Put the Kotlin distribution’s `bin` directory on PATH and set ANDROID_HOME to the SDK directory. Run
the following commands in the project directory. The build runs offline once
the SDK tools are installed.

```sh
python3 build.py
tools="$ANDROID_HOME/build-tools/36.0.0"
# First build only. Keep the key and password for future updates.
keytool -genkeypair -alias home -keyalg EC -groupname secp256r1 -validity 10000 \
  -storetype PKCS12 -keystore ~/butler-home-release.p12
"$tools/apksigner" sign --ks ~/butler-home-release.p12 \
  --out build/butler-home.apk build/butler-home-unsigned.apk
"$tools/apksigner" verify --verbose build/butler-home.apk
```

To install by USB with Android platform-tools, enable USB debugging and run
`adb install -r build/butler-home.apk`. Updates need the original app ID and
signing key. A differently signed APK with the same ID cannot update an
existing install. Removing a launcher erases its saved layout.

## Optional companion integration

The default build runs on its own. A compatible companion can open the
notification shade on a downward swipe, refresh its visible energy widget,
and receive approximate location for its weather widget with Android permission.
It also receives widget page-entry signals. For an existing deployment, create
`local/profile.json` using the deployment’s original IDs and build with
`python3 build.py --profile local/profile.json`. Example values:

```json
{"applicationId": "org.example.home", "companionPackage": "org.example.companion"}
```

The companion must implement the launcher receiver and widget contract in the
source and use the same signing identity. The private profile and signing
material stay outside Git. Omit the companion setting for standalone builds.

## Renderer test

```sh
mkdir -p build/test
kotlinc src/dev/butlerhome/launcher/BoxBlur.kt -d build/test
javac -cp build/test -d build/test tests/BoxBlurTest.java
kotlin -cp build/test dev.butlerhome.launcher.BoxBlurTest
```

On Android 13 and newer, launcher surfaces use a native
port of the [Glisse wallpaper lens](https://github.com/0kzh/glisse/blob/91ea5e93786588b57c952ba28add1a4192caecc0/src/internal/optics.ts)
when a launcher wallpaper is available. The [Glisse MIT license](res/raw/glisse_license.txt)
is included in the APK.

Released under the MIT License.

## Settings round-trip test

Use the Kotlin CLI, the Android platform jar, and the Android implementation of
the JSON library (on Debian, `libandroid-json-java`). Run from the project
directory:

```sh
sdk="$ANDROID_HOME/platforms/android-36/android.jar"
json=/usr/share/java/com.android.json.jar
src=src/dev/butlerhome/launcher
mkdir -p build/test
kotlinc -classpath "$json:$sdk" "$src/BoxBlur.kt" "$src/LensImage.kt" "$src/SampledLens.kt" "$src/HomeSettings.kt" "$src/HomeStore.kt" "$src/SettingsBackup.kt" "$src/RestoredWidgets.kt" \
  tests/SettingsBackupTest.kt -d build/test/settings.jar
kotlin -classpath "build/test/settings.jar:$json:$sdk" dev.butlerhome.launcher.SettingsBackupTestKt
```

## Gesture tests

Build the test launcher, sign it with a test key, and run it on an unlocked lab
device with a home-screen widget that needs no configuration. The scrolling
test checks page, list, and stack swipes. The editing test opens the picker,
binds real widgets, resizes and stacks them, rearranges stack members, and
checks that the edited layout survives a settings round trip. The shortcut test
holds and drags apps across the drawer, home, dock, and folders, then checks
folder names and membership after restore. All three use a separate test package.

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
