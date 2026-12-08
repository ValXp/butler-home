# Butler Home

> **Vibe-coded project.** Butler Home was designed and built end to end with AI coding agents. Expect occasional quirks.

Butler Home is an offline launcher for Android 11 and up. Swipe left for apps, right for widgets, and keep your favorites in a dock that picks up the colors of your wallpaper.

[Download the signed APK](https://github.com/ValXp/butler-home/releases/latest)

## Find an app by letter

The gold ring in each demo marks where the screen is being touched. Swipe left to open the side drawer. Slide a finger along its alphabet to skip through the app list, or tap the search field to type a name.

![The side drawer opens over Home. A finger slides down the alphabet rail and back up as the app list follows.](docs/images/app-drawer.gif)

## Stack two widgets and move them together

Swipe right to the widget page. Hold an empty spot to edit, then use **Edit → Add Widget** to add a widget. Drag one widget onto another to stack them. Move the stack as a unit, tap **Done**, and swipe up or down inside it to switch widgets. Dots along the right edge briefly show your position. Hold a widget or stack for its editing options.

![A digital clock is dragged onto an analog clock. The pair moves to a new position, then a vertical swipe switches between the clock faces.](docs/images/widget-stack.gif)

## Tune Liquid Glass

Hold an empty spot on Home and open **Edit → Launcher Settings → Liquid Glass**. One slider changes the dock, drawer, search field, folders, menus and edit controls together. Android’s Light and Dark modes switch the glass between a pale tint and charcoal, even while a menu is open. Clear bends sharp wallpaper along the rim, Halfway adds a light blur, and Tinted spreads the wallpaper colors across the glass. Follow the slider from the default through clear and fully tinted, then back again. The close-up underneath shows the dock updating live on Home as the slider moves. On Android 13 and up, choosing a wallpaper also lets the glass refract the image behind it.

![Close-up of the Clear–Tinted slider and the matching dock. The wallpaper shows through the clear dock, then softens behind the icons as tint increases.](docs/images/liquid-glass-dock.gif)

## Make it your home screen

1. Download the APK from the release link above and open it. If Android asks, allow the app you used to open the file to install it.
2. Open **Butler Home**, hold an empty spot, and choose **Edit → Launcher Settings → Use as home**.
3. To switch back, select your previous launcher under **Settings → Apps → Default apps → Home app**.

Hold an app in the drawer to drag it. Release your finger over **Cancel** to return immediately to your place in the drawer. Drop the app on **Uninstall** to open Android’s confirmation.

The dock starts empty. Hold an app in the drawer to place it on Home or in the dock. Drop one app onto another to make a folder. Hold an empty spot on either Home or the widget page to enter edit mode. Tap **Edit** for **Add Widget** or **Launcher Settings**, and tap **Done** to finish. Adding a widget places it on the page you’re editing. In edit mode, drag a widget’s bottom-right corner to resize it.

Open **Edit → Launcher Settings → Wallpaper → Choose photo** to use a single image. To cycle through a folder instead, turn on **Rotate every 30 minutes**. Turn it off to keep the current image or choose another photo. Choose **Icon pack** in **Launcher Settings** to apply any installed Android icon pack across Home, the dock, folders, and the app drawer, or return to **Default**. Adjust **Dock size** and **Dock icon spacing** in **Launcher Settings** to resize the dock or tune the gap between icons with a live preview. Turn on **Swipe down for notifications** in **Launcher Settings** (off by default) to pull down the notification shade from the home screen; enabling it explains and links to Android’s Accessibility permission, which Butler Home uses only to open notifications. Turn on **Notification badges** in **Launcher Settings** to show unread notification counts on home screen icons, dock icons, and folders; enabling it explains and links to Android’s Notification Access permission, which Butler Home uses only to count active notifications. Choose **Swipe up app** in **Launcher Settings** (off by default) to launch any installed app by swiping up on the home screen. Use **Export settings** and **Import settings** in the same menu to transfer a layout. After a fresh install, tap restored widgets to reconnect them and grant access to the wallpaper folder again if prompted.

## Development and credits

Build, signing, USB installation, optional companion integration, and test commands are in the [development guide](docs/development.md).

Butler Home is released under the [MIT license](LICENSE). Its Android 13+ glass renderer uses a native port of the [Glisse wallpaper lens](https://github.com/0kzh/glisse/blob/91ea5e93786588b57c952ba28add1a4192caecc0/src/internal/optics.ts). The APK includes the [Glisse license](res/raw/glisse_license.txt).
