<div align="center">

<h1><img src=".github/assets/logo.svg" alt="RSSignal" width="239" height="64"></h1>

**Cut the noise. Keep the signal.**

[![CI/CD](https://github.com/Pexers/rssignal/actions/workflows/cicd.yml/badge.svg)](https://github.com/Pexers/rssignal/actions/workflows/cicd.yml)
[![Release](https://img.shields.io/github/v/release/Pexers/rssignal?label=APK)](https://github.com/Pexers/rssignal/releases/latest)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](#android)
[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin&logoColor=white)](shared)

<a href="https://play.google.com/store/apps/details?id=com.pexers.rssignal"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80"></a>

[**Open the web app**](https://pexers.github.io/rssignal/) ·
[**Download APK**](https://github.com/Pexers/rssignal/releases/latest/download/rssignal.apk) ·
[Releases](https://github.com/Pexers/rssignal/releases) ·
[Report a bug](https://github.com/Pexers/rssignal/issues) ·
[Request a feature](https://github.com/Pexers/rssignal/issues)

</div>

---

RSSignal is a small, fast news reader for **Android** and the **web**. Follow
topics as live Google News searches, or any RSS or Atom feed, and read the
latest headlines in a frosted-glass home-screen widget.

- **Glanceable.** The headlines sit on your home screen. Step between feeds
  with the arrows, tap a headline to read it, or tap the title to open the
  app.
- **Private by design.** No sign-up, no ads, no tracking and no servers of
  ours. The app talks to the news sites and your own Google Drive directly.
- **In sync.** Connect Google Drive and the same feed list follows you
  between your phone and the browser.

| Android widget | Web app |
| :---: | :---: |
| <img src=".github/assets/widget.png" alt="The home-screen widget in light and dark mode" width="400"> | <img src=".github/assets/web.png" alt="The web app showing the same feeds in a browser" width="455"> |
| *A glass card for any wallpaper, light or dark.* | *The same feeds in the browser, synced through Google Drive.* |

## Table of contents

- [Features](#features)
- [Getting started](#getting-started)
- [How it works](#how-it-works)
- [Contributing](#contributing)
- [License](#license)

## Features

- **Topics from a search.** Pick **Google News** and type a topic, or paste
  a Google search link such as `google.com/search?q=climate&tbm=nws&tbs=sbd:1`.
  Choose the news **Language** and sort by **Newest** or **Relevance**.
- **Any feed.** Pick **RSS** and paste an RSS or Atom URL, or share a link to
  the Android app.
- **Your order.** Drag feeds by their handle to reorder them; the widget
  follows.
- **Home-screen widget.** A resizable glass widget with a headline list, feed
  switcher and refresh button, in light and dark.
- **Hide sources.** Tired of a site? Tap ⋮ on one of its headlines and hide
  its news in that feed or in all of them. Unhide it any time from your list
  of hidden sources.
- **Read marks.** A small green check marks the headlines you've opened on
  that device.
- **Two-way sync.** Edit on your phone and the browser shows it, and the other
  way around.
- **Works offline.** The web app is an installable PWA, and both apps keep the
  last headlines they fetched.

## Getting started

### Android

Get RSSignal on [Google Play](https://play.google.com/store/apps/details?id=com.pexers.rssignal)
or download the [latest signed APK](https://github.com/Pexers/rssignal/releases/latest/download/rssignal.apk)
from [GitHub Releases](https://github.com/Pexers/rssignal/releases) (Android 8.0 or newer).
Open it to add your feeds, then long-press the home screen → **Widgets** → **RSSignal**.

### Web

Open [pexers.github.io/rssignal](https://pexers.github.io/rssignal/) in any
modern browser. Install it from the address bar to use it like an app. To
follow Google News topics in the browser you deploy a free proxy once, see
[below](#the-browser-proxy-web-only).

## How it works

### Sync

Your feeds, settings and hidden sources are one small file, `rssignal.json`,
in a hidden folder of your Google Drive that only RSSignal can see (and
RSSignal can't see anything else). Every edit is stamped with the time and the
newest copy wins. Connecting a new device merges both lists, so nothing is
lost.

### The browser proxy (web only)

Browsers can only read sites that allow it, and Google News doesn't. So to
follow topics on the web you deploy your own free proxy on Google Apps Script,
once: the **Proxy** dialog gives you the code, already locked with your private
key, and walks you through three steps. It runs in your Google account, costs
nothing and only answers your requests. The Android app doesn't need it.

## Contributing

Issues and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md)
for the project structure, the stack, how to build and test, and the
one-time Google Cloud and GitHub setup.

## License

Released under the [Apache License 2.0](LICENSE).

Made by [Pexers](https://github.com/Pexers). If RSSignal keeps you in the
loop, consider giving it a ⭐.
