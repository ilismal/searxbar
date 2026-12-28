<p align="right">
  <a href="README.md"><img src="docs/bandera-es.svg" alt="" width="18" height="13"> Español</a> ·
  <img src="docs/bandera-en.svg" alt="" width="18" height="13"> <strong>English</strong>
</p>

# SearxBar

A simple Android app to search your [SearXNG](https://github.com/searxng/searxng) instance, with Material 3
design, a home screen widget and support for instances protected with
[Cloudflare Access](https://developers.cloudflare.com/cloudflare-one/applications/).

<p align="center">
  <img src="docs/en/screenshots/home.png" width="19%" alt="Main screen">
  <img src="docs/en/screenshots/results.png" width="19%" alt="Search results">
  <img src="docs/en/screenshots/instance-picker.png" width="19%" alt="Public instance picker">
  <img src="docs/en/screenshots/settings.png" width="19%" alt="Settings">
  <img src="docs/en/screenshots/widget.png" width="19%" alt="Widget on the home screen">
</p>

## Features

- **Your instance, your rules**: enter the URL of any SearXNG instance (including `http://` on your local network).
- **Public instances**: choose one from the [searx.space](https://searx.space) list, sorted by speed, with uptime,
  TLS grade and version.
- **Cloudflare Access**: if the instance is protected, the app takes you to the Access login (and to the identity
  provider: Google, GitHub, Okta, email PIN…) and, when you are done, returns to the search you were making.
- Search bar **widget** (4×1, resizable) with Material You colors.
- **Material 3** with dynamic colors (Android 12+) and dark mode.
- Results open in an in-app tab (Custom Tab), in the browser or inside the app.
- **Suggestions as you type**, through the instance itself (DuckDuckGo by default; also Google, Qwant or the provider
  configured in the instance). They work with Cloudflare Access too.
- **Long-press a link** to open it in the default browser, copy it or share it.
- System integration: *Share → SearxBar*, *Search with SearxBar* when selecting text, and web searches (`WEB_SEARCH`).
- **In English and Spanish**: it uses the system language or, from Android 13 on, the one you choose for the app in
  *system Settings → Languages → App languages*.

## Installation

[<img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="60">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ilismal/searxbar)

With [Obtainium](https://github.com/ImranR98/Obtainium) you get updates straight from the GitHub releases. You can also
download the APK from the [latest release](../../releases/latest) and install it by hand (you will have to allow
installs from unknown sources). Requires **Android 8.0** or later.

## Usage

1. Open the app and tap **Enter URL** (or **Choose from searx.space** to use a public instance).
2. Type in the search bar and press the search key.
3. Optional: long-press the home screen → **Widgets** → **SearxBar** to add the search bar.

The ⋮ menu lets you reload, share the link, open the page in the browser, go to the instance's home page and sign out of
Cloudflare Access.

### Cloudflare Access

When there is no Access session or it has expired, Cloudflare redirects to `https://<team>.cloudflareaccess.com/…`.
SearxBar follows that redirect **inside the app**, as well as the identity provider's pages for as long as the login
lasts; once you are authenticated, Access sets the `CF_Authorization` cookie and takes you back to the original search.
All other external links open outside.

- If the server answers **401/403**, a message appears with **Sign in**, which deletes the Access cookie and forces a
  new login.
- **Settings → Identity provider compatibility** (on by default) hides the WebView marker in the *user agent*. Google,
  among others, blocks OAuth sign-in inside WebViews.
- **Settings → Clear cookies and data** removes the whole session and the preferences saved by the instance.

## Building

Requirements: Android Studio (or JDK 17 or later + Android SDK 37).

```sh
./gradlew assembleDebug
# APK in app/build/outputs/apk/debug/app-debug.apk
```

### Signed release

Create a `keystore.properties` file in the project root (it is in `.gitignore`):

```properties
storeFile=/path/to/your-key.jks
storePassword=…
keyAlias=…
keyPassword=…
```

and run `./gradlew assembleRelease`. Without that file, the release APK is built unsigned.

## Structure

```
app/src/main/java/app/searxbar/
├── MainActivity.kt           # Search bar + WebView, navigation and Cloudflare Access
├── CloudflareAccess.kt       # Access URL detection, sign-out and session removal
├── SettingsActivity.kt       # Settings (instance, links, compatibility, clear data)
├── InstancePickerActivity.kt # Public instance picker
├── Suggestions.kt            # Suggestions through the instance's /autocompleter
├── SuggestionAdapter.kt      # Suggestions dropdown
├── SearxSpace.kt             # Download and filtering of the searx.space list
├── SearchWidgetProvider.kt   # Home screen widget
├── Prefs.kt                  # Preferences and URL normalization
└── SearxBarApp.kt            # Dynamic colors
```

The texts are in `app/src/main/res/values/strings.xml` (English, the default language) and
`app/src/main/res/values-es/strings.xml` (Spanish). The website is in `docs/`, with its English version in `docs/en/`.
The code and its comments are in Spanish.

## License

[WTFPL](LICENSE): do whatever you want.
