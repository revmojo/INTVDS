# INTVDS: dual-screen Intellivision for the AYN Thor

> **Not affiliated with or endorsed by Intellivision Entertainment or Mattel.** Intellivision is a
> trademark of its owner. INTVDS is a free, non-commercial emulator front end. It comes with no BIOS,
> games, overlays, box art or manuals: you must supply your own `exec.bin` and `grom.bin` BIOS files
> and game ROMs, from cartridges and hardware you own or that you are otherwise legally entitled to use.

Milestone 2. The game runs on the top (default) display; a 12-key keypad runs on the
built-in bottom display ("Screen-2") as a Presentation window owned by the game activity. (Not a
second Activity: the Thor plays any app with an activity on the bottom screen at its separate,
often low, bottom-screen volume.)

Single-screen devices (foldables, phones, tablets): the game and the keypad share one window,
split by `SplitLayout`. On a foldable half-open in tabletop posture the game is above the hinge and
the keypad below it, like the Thor; half-open like a book, the game is left and the keypad right.
Flat, on the cover screen or on a phone, the split follows the window's shape. The split moves live
as the device is folded, unfolded or turned, without restarting the game. Without a game controller
an on-screen disc and action buttons sit beside the keypad; they hide once a Bluetooth or USB
controller is connected or used (Back › Touch controls: Auto / On / Off).

**Tested only on the AYN Thor Base model.** Other Thor models and other dual-screen handhelds
may work, but haven't been tried. The single-screen and foldable layouts have been tried only in
the Android emulator, not on a real foldable.

## Screenshots and video

Screenshots and a walkthrough video are coming soon.

Other dual-screen handhelds: the keypad goes on the built-in screen Android marks for
presentations (the Thor's "Screen-2", a handheld's second panel generally) and the game on the
largest other built-in screen; opened on the keypad screen, the app moves itself to the game
screen. Docked TVs, HDMI, wireless and screen-recording displays are never used. Layout sizes are
written for the Thor (1920x1080 top, 1240x1080 bottom) and scale to the screens' real resolution.
To try other sizes without the hardware, debug builds accept simulated displays, for example in
the Android emulator:

    adb shell settings put global overlay_display_devices 1024x768/240
    adb shell wm size 1080x1920 && adb shell wm density 320

- `app/src/main/cpp/intvds_jni.c`: JNI frontend. Emulation thread paced by AAudio blocking writes,
  nearest-neighbour integer scaling into an ANativeWindow, controller state as atomics.
- `app/src/main/java/com/intvds/`: `GameActivity` (top), `BottomScreen` + `SecondPane` (bottom: `KeypadView` / `GameInfoView`),
  `SplitLayout` (one-screen split at the hinge), `TouchControls` (on-screen disc and action buttons),
  `Controller` (shared input fed by both screens), `Displays` (picks the game and keypad screens, never an external TV; `Ui` scales layouts).
- `third_party/FreeIntv`: FreeIntv at the commit in `core/FREEINTV_COMMIT` with
  `core/patches/freeintv_intvds_keypad.patch` and `core/patches/freeintv_cart_reload.patch` applied (GPLv2 or later).
- `core/`: Milestone 1 standalone core build and headless test runner.

## Build and run

    ./gradlew assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

On first launch a step-by-step setup walks through the folders, each picked with Android's folder
picker: a welcome page, then the **BIOS** folder (`exec.bin` and `grom.bin`, checked) and the
**games** folder (`.int`, `.bin`, `.rom`, or `.zip` with a ROM inside; sub-folders aren't searched
yet; the game count is shown), both required, then optional **box art**, **overlays**, **save
states** and a **ScreenScraper** account (each can be skipped), and a closing page. Back/Next move
between steps (B also goes back). Change any of them later under Back › Folders. For testing,
`adb shell am start -n com.intvds/.GameActivity --ez com.intvds.SETUP true` opens the steps again.

The main screen is a **library**: every game as a box-art tile (a title tile when there's no art).
Art is matched by file name; anything after `__` is ignored. The art folder can be a plain folder of
images or a scraper media folder: ES-DE `covers` and Cocoon `icon` are found automatically, also
under an `intellivision` sub-folder. While the library shows, the bottom screen shows the selected
game (tap it to play). D-pad moves, A plays.

Settings menu: the handheld's Back button (from either screen, or B outside a game) opens a
drawer from the left with Resume game / Close game (in a game), Folders and Quit INTVDS. Save state / Load state are there too during a game.
The game pauses while it is open.

Save states: one per game, RetroArch's format and name (`<game>.state`, i.e. slot 0), so they
work with RetroArch's FreeIntv core both ways. Written as RetroArch does by default (RASTATE
container, RZIP-compressed); compressed, uncompressed and old raw states all load. They go in
the optional save states folder (pick RetroArch's, e.g. `RetroArch/states/freeintv`), or app
storage if none is chosen. D-pad and A, or touch; B, Back or a tap outside closes it.
The BIOS files are copied into app-private storage and the chosen game into the cache before it
loads, because the core needs real file paths. Nothing is bundled with the app.

For tests, with folders already set:
`adb shell am start -n com.intvds/.GameActivity --es rom /absolute/path/game.int`

## Controls (guesses, to be confirmed)

Gamepad (either screen; Thor routes it to the last-touched screen): d-pad or left stick = disc
(stick gives 16 directions), A = right action, B = left action, X = top action, Y = last keypad key,
Start = pause, Select = swap controllers, L2/R2 = Clear/Enter, L3/R3 = 0/5.
Keypad screen: 12 keys. Back opens the settings menu, which also has Switch to P1/P2 (moves gamepad
and keypad together) and Pause (the game's own pause, like Start).
Single-screen devices without a controller: on-screen disc (16 directions, like the left stick) and
Top / Left / Right action buttons beside the keypad.

Scraping: in the library, Back › Scrape art & info downloads box art (or the title screen) and
game info (year, publisher, genre, players) from libretro's public databases, no account
needed. Games are matched by checksum (file name as a fallback). Results are kept in app
storage; covers in the box art folder take priority over scraped ones. It also gets each game's title screen and a gameplay screenshot (shown on the bottom
screen with the info) and finds its manual in the Internet Archive's Intellivision manuals
collection. Manuals: Y in the library, or Manual in the menu (also during a game, which pauses).
The PDF downloads the first time and is kept; the viewer shows a page or two-page spread at a
time (d-pad or L1/R1 or tap to turn, B to close). Pinch or double-tap to zoom in, drag to move
around, double-tap again to zoom out; zoomed pages are re-rendered sharper.

CRT filter: Back › CRT filter turns it on or off (remembered). The game picture is drawn with
OpenGL ES; with the filter on, a shader adds scanlines (wider on bright lines), an
aperture-grille mask, a little horizontal softness, slight screen curvature and a vignette.
Off draws sharp pixels.

Library view: the button at the top right of the library (or Back › View) switches between Grid (the default), Large tiles (4 across),
Carousel (one big cover in the middle; d-pad left/right, up/down jumps 5; tap the middle cover to
play, a side one to move to it, or swipe) and List (a text list; left/right jumps 10). Remembered.

Filter: the funnel button beside it shows all games, Favorites, Recently played (newest first,
the last 30 games started) or one category (Sports; Action & Arcade; Strategy, Simulation & RPGs;
Racing; Board & Card Games; Gambling & Casino; Educational; Other), each with its game count; the
funnel turns gold while filtering. Remembered. Categories come from a built-in list of
Intellivision titles (`Categories.kt`); other games use the genre scraping found, or Other.

Favorites: tap the heart on the bottom screen, press X in the library, or use Back › Add to
favorites. Favorites show a gold heart on their cover.

Picture shape: Back › Picture cycles through Fill (full height, square pixels, 352:224, the
default), 4:3 (a classic TV shape, 1440x1080 on the Thor) and Integer (the largest whole-number
scale, 4x = 1408x896, so every pixel is the same size). Remembered.

Controller overlays (optional): Folders › Overlays folder. Pick the folder with your overlay
images (one card per game, named like the game, e.g. "Astrosmash.png"; a folder holding an
unzipped overlay pack also works). INTVDS never ships overlays. When a game starts, its card
fills the middle of the bottom screen and the 12 keys become touch areas over the spots printed
on it (a pressed key lights up). The card is cropped to its control area (no title strip or
rounded bottom) so the keys come out bigger. Names match loosely, as for box art. Games with several cards
("Microsurgeon [Left]" / "[Right]") show the card for the current player (P1 = Left, P2 =
Right); the Card button under P1 switches cards. Without an overlay, the plain keypad shows.

ScreenScraper (optional): Folders › ScreenScraper account › Set up… takes a screenscraper.fr
username and password (kept in app storage on the device only; Check tests them). When set,
scraping also looks each game up on ScreenScraper for a description (shown on the bottom
screen) and fills in info, art, title screens, screenshots and manuals libretro didn't have.
ScreenScraper also requires a developer ID per app. A build can carry one from
local.properties (never committed):

    screenscraper.devid=...
    screenscraper.devpassword=...

Without that, the account screen asks for a developer ID as well. If ScreenScraper refuses
(wrong login, daily quota used up, servers closed) it stops asking for that scrape and the
summary says why; the libretro results are kept.

## Bugs, ideas and contributions

INTVDS is a hobby project, maintained in my spare time with no guarantees: issues and pull
requests are welcome, but I may be slow to answer, and not every request will be taken up.

To report a bug, open an issue and include:

- the device (for example AYN Thor) and its Android version;
- the INTVDS version (Back › About & licences);
- the game, if it happens in one game only;
- what you did, what you expected, and what happened instead;
- a screenshot or a short video, if it helps.

Please don't attach or link BIOS files or game ROMs. Pull requests should keep the app free,
non-commercial and GPL (version 2 or later), and must not add BIOS, games, overlays, box art
or manuals.

## Licence

INTVDS is free software under the GNU General Public License, version 2 or (at your option) any
later version: see [LICENSE](LICENSE). It has to be GPL because it links the FreeIntv core
(GPLv2 or later). Third-party code in the app (FreeIntv, libretro-common, stb_image, the Kotlin
standard library, and the "Intellivision" header font by Goatmeal, which is CC BY-NC-SA 3.0
and so keeps the app non-commercial), what is not included (BIOS, games, overlays, art, manuals), and the online
sources the scraper reads are listed in [licenses/NOTICES.txt](licenses/NOTICES.txt). The app shows
the same notices and licence texts under Back › About & licences; they are packaged from
`licenses/`.
