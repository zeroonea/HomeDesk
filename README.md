# HomeDesk (Android)

Small Android app that opens your web apps full screen, with no browser address bar or tabs.
Starts with an empty list: tap + to add your web apps, then edit, reorder or delete them in HomeDesk.
In HomeDesk every saved web page is called an **app**.

## Install on the phone
1. Download `HomeDesk-<version>.apk` from the [Releases](../../releases) page on the phone (or copy a local build
   of `HomeDesk.apk` to it).
2. Open it from the phone's file manager. Android asks to allow installs from that app. Allow it once.
3. Updates: build again and install the new APK over the old one. Your apps, usage history and logins stay.
   This only works while `keystore/` (the signing key) is kept. Without it Android refuses the update.

## Using it
- Opening HomeDesk from its icon shows the list, or goes straight to the **start app** if you picked one with the
  "Open automatically when HomeDesk starts" option in an app's Edit box. Back › All apps shows the list.
- Tap an app to open it. Full screen is off by default. The round button on the page toggles it: tap it to
  switch, drag it anywhere in the window, over the tab strip and address bar too (it stays where you leave it). Back › Full screen does the same.
- Each app gets its own entry in Android's Recents, so a remote desktop and a webmail can be open at the same time and switching between them doesn't reload either one.
- **Back** opens a menu (Go back a page / Full screen / Reload / Hard reload / All apps / Close) instead of leaving the page, so a
  stray back swipe can't drop an RDP session.
- **Hard reload (ignore cache)** is like Ctrl+Shift+R: it removes the page's service workers and Cache Storage, then reloads
  with the HTTP cache bypassed, so changed CSS/JS files are fetched fresh. Logins and cookies stay.
- "Go back a page" works like the browser back button. Cloudflare Access login pages are dropped from the history.
  Opening an app has no slide animation, and its renderer is marked important so Android keeps it alive in the background.
- Swipe from the top or bottom edge to show the status and navigation bars for a moment.
- The list shows each app's name and usage (time on screen today, last used), not its web address.
- App **⋮** menu (or long-press): Edit, Usage, Add to home screen (an icon that opens the app directly), Move up/down, Delete.
  Long-pressing the HomeDesk icon also lists the first 4 apps.
- **Usage** (top bar of the list): on-screen time for Today / 7 days / 30 days, a daily chart stacked by app colour,
  and apps ranked by time with how often each was opened. Tap an app there (or ⋮ › Usage) for that app alone.
  Only time an app is on screen counts (a card waiting in Recents doesn't). The data stays on the phone for 90 days;
  ⋮ › Clear usage history on the Usage screen deletes it, and deleting an app deletes its history.
- **Desktop site** (per app, in Edit, or Back › Desktop site / Mobile site on the page, which reloads it): asks the
  website for its computer version with a desktop Chrome (Linux) user agent and "not mobile" client hints, like
  Chrome's Desktop site.
- Per-app options: full screen, keep screen on, open at start, and **keyboard covers the page**. Turn that last one on
  for remote desktop pages such as Guacamole, whose mobile layouts expect the keyboard to overlay the page (like Chrome's
  `interactive-widget=overlays-content`), and the app blurs the text field when the keyboard closes.
  Leave it off for normal web pages: the page then shrinks to the area above the keyboard.
- **Hold on a link** (or right-click) for a menu: Open in new card / Open in new tab / Open in default browser /
  Copy link address.
  *New card* is its own window (own card in Recent apps) using the same app's settings. *New tab* adds another page
  inside the current card; the Back menu then has "Tabs (n)" to switch and "Close this tab". Tabs live as long as the
  card (not kept across an app restart); the web-notification bridge works only on the app's own (first) tab.
  While a card has more than one tab, a tab strip on top shows each tab's favicon and name (the web page's title; the
  app's name or the host until the page has one) — tap to switch, ✕ to close (asks first); it hides again with a single tab.
  **Reorder:** hold a tab until it lifts, then drag it sideways (the strip scrolls at its ends); with a mouse/touchpad
  just click and drag. Hold and let go without moving for the tab menu. The app's own tab always stays first.
  Browser bar (back, forward, editable address, reload): a card/tab showing a page under the address of **any app
  listed in HomeDesk** has no bar and looks like that app; any other web address gets the bar, like a normal browser.
  Cards and extra tabs also have "Open in default browser" in the Back menu.
- **Bookmarks** (for normal browser tabs; separate from the app list, never shown there): tap ☆ in the address bar
  to save the page (named after its title); it turns ★, and tapping ★ edits or deletes that bookmark. A new empty tab
  (Create new tab) shows your bookmarks as its start page (hold one: Open in new tab / Open in new card / Edit / Copy
  address / Delete). Typing in the address bar lists matching bookmarks (name or address) under it; Enter still opens
  or searches what you typed. Hold ☆ or use the full-screen button's menu › Bookmarks… to open one in a new tab.
  **⋮ › Bookmarks** on the app list manages them: + Add, Edit, Move up/down, Delete, Copy address, and
  Export / Import a JSON file (import adds to the list and skips addresses already saved), to copy them to another
  device. Tapping a bookmark there opens it in its own browser card (a window with the address bar, not tied to any
  app; no usage is counted). Bookmarks stay on the device; favicons are saved with them once a page sends one.
- **Profiles** (⋮ › Profiles on the app list): separate logins, cookies and site data (local storage, IndexedDB,
  service workers), so the same website can be open with different accounts in different tabs. Apps in HomeDesk's list
  always use **Default**; profiles are for other tabs: hold a tab › *Profile: …* (the tab reloads its address in the
  new profile; its back/forward history is lost), link menu › *Open in new tab as…*, and *Create new tab* asks which
  profile once there is more than Default. Links, new cards and bookmarks opened from a profile tab stay in its profile.
  A profile tab always shows the address bar with the profile's coloured letter (tap it to switch) and a coloured
  outline; its tab chip is outlined in that colour too. Downloads send the tab's own profile login.
  **Add profile:** *Empty* (signed out everywhere) or *Copy of* Default / another profile, a full copy of its folder
  (`app_webview/Default` or `app_webview/Profile N`, minus caches). WebView keeps those databases open, so a copy
  closes every HomeDesk window, `CloneActivity` (own process `:clone`, never loads WebView) stops the main process,
  copies, then opens HomeDesk again; pages aren't reopened. Rename/colour any time. *Delete* removes the profile and
  its data at once if no page used it since HomeDesk started, else on the next start (WebView can't delete a
  profile that is loaded). Needs a WebView with multi-profile support; older ones show a note instead.
- **Developer tools:** touch and hold (or right-click) the floating full-screen button for a menu: Full screen /
  Create new tab (a normal browser tab, address bar always shown) / Bookmarks… / Open app in new tab (pick any app of the list; it
  opens as a tab in this card) / Developer console / remote debugging.
  The address bar works like Chrome's: a web address is opened (https:// added if missing), anything else is a Google search.
  **Right-click or hold a tab** in the strip: Copy current URL / Lock path / Move left / Move right / Move to end / Close tab. *Lock path* keeps the tab at the
  current address and below it (locked to `https://host/ai`: `/ai`, `/ai/x` are fine, `/aws` or another host is
  refused, also for redirects and the address bar); Unlock path undoes it. Locked tabs show 🔒. The console (per tab) lists the page's `console.log/warn/error` output since it
  opened and has a prompt that runs JavaScript in the page. Its **Network** tab records the page's requests from the
  moment it is opened until the console closes (*Reload* catches the page load): status, method, name, type, size,
  time; filter by URL and by type (Fetch/XHR, Doc, JS, CSS, Img, Media, WS, Other); tap a request for its URL, headers,
  timing, Copy URL / Copy as cURL (with the tab's cookies) / Copy response. Sources (`NetLog`): WebViewClient
  `shouldInterceptRequest` + error callbacks (every request, also in frames) and the page's Performance resource
  timing (status, duration, sizes). *Bodies* (per tab, off by default; turning it on reloads the page) adds a script to
  every frame that wraps fetch / XMLHttpRequest / WebSocket for response headers, request and response bodies (text,
  first 100k characters) and WebSocket messages; it sends nothing while the Network tab isn't recording. Not seen:
  requests made by service workers. For elements turn on *remote debugging* (off by default), connect USB and open
  `chrome://inspect` in Chrome.
- **Clipboard:** Android's WebView never shows Chrome's "Allow clipboard?" prompt and blocks pages from reading the
  clipboard. HomeDesk adds a bridge (`ClipboardBridge`, only on each app's own origin) for navigator.clipboard
  readText/writeText/read/write and the clipboard permission query. Reading asks once per app (Allow / Block /
  Not now); the choice is the app's **Clipboard** setting in Edit (Ask / Allow / Block). Copying from the page to the
  phone needs no prompt unless the app is blocked. Android shows its own "pasted from clipboard" notice on reads.
- **Notifications:** WebView has no web Notification API (pages just see "denied"). `NotificationBridge` replaces
  window.Notification / registration.showNotification / the "notifications" permission query on each app's origin
  and posts real Android notifications. When a page asks: HomeDesk asks Allow / Block / Not now (the app's
  **Notifications** setting in Edit), then Android asks its own permission once (if refused for good, HomeDesk offers
  Android's settings). Same tag replaces the earlier notification. Tapping one brings back that window and fires the
  page's onclick. Works while the window is open (also in the background); no push after it is closed.
- **Microphone:** WebView refuses every getUserMedia request unless the app grants it, so voice recording and
  Guacamole audio input never worked. `MediaPermissions` now answers it like Chrome: when a page asks, HomeDesk asks
  Allow / Block / Not now (the app's **Microphone** setting in Edit: Ask / Allow / Block), then Android asks its own
  microphone permission once (if refused for good, HomeDesk offers Android's settings). Pages outside the app's own
  address (tabs) are asked every time and never remembered. Camera requests are refused.
- **Sound:** pages can play sound without a tap first (autoplay is on), also while the window is in the background.
- **Read aloud:** WebView has no Web Speech synthesis, so a page's "listen" / read-aloud button stayed silent.
  `SpeechBridge` replaces `speechSynthesis` and `SpeechSynthesisUtterance` on every page with Android's text-to-speech
  (the phone's TTS engine and its voices; language, voice, rate, pitch and volume are honoured; plays at media volume).
  No permission needed. Speech stops when the page changes. Pause/resume are not supported (Android TTS has none).
- HTTP basic auth gets a sign-in dialog with "Remember on this phone". The login is stored in
  the app's private storage (not encrypted). If a saved login is rejected, the dialog shows again.
- Pages keep running in the background (not paused), so remote sessions stay connected while you use other apps,
  until Android itself stops the app or the phone sleeps.
- Downloads go to the phone's Download folder. File uploads use the normal Android file picker.
- **Touchpad settings** (⋮ on the app list): for keyboards with a touchpad on tablets whose system hides Android's
  Touchpad page (Xiaomi HyperOS). Tap to click, tap dragging (tap, tap again and hold to drag or select text),
  natural scrolling, bottom-right corner right-click, three/four finger gestures, pointer acceleration and pointer
  speed, plus Reset to defaults and Android's touchpad gestures tutorial. These are Android's own `touchpad_*` values in
  Settings.System; Android lets only system/root/shell change them, so HomeDesk connects to the tablet's own
  **Wireless debugging** like `adb` on a PC (`AdbShell`, using [libadb-android](https://github.com/MuntashirAkon/libadb-android)).
  Pair once: tap Pair (Developer options open), turn on Wireless debugging, tap "Pair device with pairing code",
  then pull down the notifications and type the 6 digits into HomeDesk's "Enter pairing code" notification
  (or "Type the code here" with Settings in a floating window). Wireless debugging lists HomeDesk under Paired
  devices. After that the screen works whenever Wireless debugging is on (needs Wi-Fi); turn it off again when done.
  Changes apply right away and survive restarts. HomeDesk's ADB key is kept in no-backup app storage.
  From a PC instead: `adb shell settings put system touchpad_tap_dragging 1`.

## Install over Wi-Fi from a PC
Pair the phone once under Developer options › Wireless debugging. With Wireless debugging on, the port is shown on
that screen and changes each time:
```
adb connect <phone-ip>:<port>
adb install -r HomeDesk.apk
```
Installing restarts the app, so open pages reload and remote sessions reconnect.

## Build (Windows, needs only Docker Desktop)
```
powershell -File build.ps1
```
Builds in a `gradle:8.11.1-jdk17` container. The Android SDK and Gradle caches live in the Docker volumes
`homedesk-android-sdk` and `homedesk-gradle`. The first build downloads them, later builds are quick.
`docker/check.sh` verifies the APK signature and runs lint.
Bump `versionCode` in `app/build.gradle` for each release you install over an older one.

## Releases (GitHub Actions)
`.github/workflows/build.yml` builds the APK on every push and pull request (download it from the run's
artifacts). Pushing a tag `v*` also publishes a GitHub release with `HomeDesk-<version>.apk`:
```
git tag v1.9
git push origin v1.9
```
Releases are signed with your own key from these repository secrets (Settings › Secrets and variables › Actions),
so they install over earlier builds:
- `KEYSTORE_BASE64`: `keystore/release.jks` as base64 (PowerShell:
  `[Convert]::ToBase64String([IO.File]::ReadAllBytes("keystore\release.jks"))`)
- `KEYSTORE_PASSWORD`: the `password` value in `keystore/keystore.properties`
- `KEY_ALIAS`: the `keyAlias` value (`homedesk`)

Without the secrets, branch builds are unsigned and tag builds fail. `keystore/` is never committed.

## Code
Plain Java; one library, androidx.webkit (origin-restricted JS bridge for the clipboard). `app/src/main/java/com/papyper/homedesk/`:
- `MainActivity` is the app list and add/edit dialog.
- `WebActivity` is the full-screen WebView: insets/keyboard, back menu, basic auth, downloads, file picker,
  restarting after a renderer crash.
- `SiteStore` holds the apps as JSON in SharedPreferences (defaults on first start). In code an app is a `Site`.
- `UsageStore` records on-screen time per app and day (WebActivity counts resumed time, saved every minute).
- `UsageActivity` + `UsageChart` are the Usage screen.
- `Icons` makes the letter icons, Recents label, and home-screen/app-icon shortcuts.
