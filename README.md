<p align="center">
  <a href="https://hamizmohd.github.io/video.mp4"><img src="media/banner.jpg" alt="Stock Book: offline billing, stock and accounts for small Indian shops" width="100%"></a>
</p>

<h1 align="center">Stock Book</h1>

<p align="center">
  <b>An offline billing, stock and accounts app for small Indian shops.</b><br>
  Android, Kotlin, Jetpack Compose. No server, no account, eight languages.
</p>

<p align="center">
  <a href="https://hamizmohd.github.io/video.mp4"><b>▶ Watch the film (57 seconds)</b></a>
  &nbsp;·&nbsp;
  <a href="https://hamizmohd.github.io/demo.html"><b>Try the demo in your browser</b></a>
  &nbsp;·&nbsp;
  <a href="ENGINEERING.md"><b>How it works inside</b></a>
</p>

![The app making a GST bill, surviving a crash test and answering a question offline](media/preview.gif)

Everything on screen is the real app, showing a made-up demo shop.

## The problem

Many small shops keep stock, bills and customer dues in paper registers. Their internet can be unreliable, several
people share one counter, and not everyone reads English. Stock Book puts those registers on the owner's phone and
works with no connection at all.

![Home, a GST bill, the assistant and the balance sheet](media/screens.jpg)

**What it does:** GST bills with a UPI QR code and PDF, stock across several stores, batches and expiry, customer and
supplier dues, cash and bank, staff roles with their own PINs, profit and loss, balance sheet, GST reports, exports for
Tally and e-invoices, and a built-in assistant that answers questions like "sales this month" without the internet.

![New sale, item page, customer page, entries, reports, cash and bank, bill settings and the Hindi home screen](media/gallery.jpg)

## At a glance

| | |
|---|---|
| **Built in** | Six weeks, 11 November to 22 December 2026 |
| **Size** | About 76,000 lines of Kotlin, plus 29,000 lines of tests |
| **Tests** | About 1,200 automated tests, 82% line coverage |
| **Languages in the app** | English, Hindi, Marathi, Gujarati, Tamil, Telugu, Kannada, Malayalam |
| **Runs on** | Android 8.0 and newer |

## Languages and tools

| Area | Used |
|---|---|
| **App** | Kotlin, Jetpack Compose, Material 3, Coroutines, ViewModel, Navigation, WorkManager |
| **Phone features** | Barcode scanning (ZXing), Bluetooth receipt printing, fingerprint unlock, voice input, PDF making and reading |
| **Security** | AES-256-GCM, ECDH key exchange, PBKDF2, Android Keystore |
| **Cloud (optional)** | Google Sign-In and the Google Drive API, for encrypted backups |
| **Testing** | JUnit, Robolectric, Compose UI tests, Roborazzi screenshot tests, Kover coverage |
| **Automatic checks** | GitHub Actions, ktlint, detekt, Android Lint, CodeQL, OSV library scan |
| **Build** | Gradle with Kotlin scripts, R8 for the release app |
| **Browser demo** | JavaScript, HTML and CSS, with no framework |

## The interesting engineering

| Problem | What I built |
|---|---|
| **A crash must not lose the books** | Each save adds only the changed records to a journal that is synced to disk, with a full snapshot swapped in now and then. In the film the app is force-stopped a moment after Save, and the bill is there when it opens again. |
| **Two phones, no server** | Phones sync directly over the shop's Wi-Fi with ECDH keys and AES-256-GCM. A hybrid logical clock decides which edit is newer, even when a phone's date is wrong. |
| **Money that adds up** | Bill amounts and balances are worked out in whole paise, not floating point, with one rounding rule everywhere. |
| **An assistant with no AI service** | Questions in eight languages, including Hindi typed in English letters, are read by rules on the phone. Shop data never leaves it. |
| **Big shops on small phones** | A test opens, saves, encrypts and restores four years of a busy shop (144,000 bills) in 384 MB of memory. |

More detail, with a diagram: **[ENGINEERING.md](ENGINEERING.md)**

## What this project shows

| Skill | Where to see it |
|---|---|
| **Android development** | A complete app: billing, stock, accounts, reports, printing, sync and backup |
| **Software design** | Business rules sit in their own module with no Android code, and a test fails the build if a layer is bypassed |
| **Security** | Encrypted data and sync, staff permissions checked where data changes, automatic scans |
| **Testing** | Random-operation, crash, hostile-input and screenshot tests, not only simple ones |
| **Performance** | Measured on a real low-cost phone, then tested with 144,000 bills in limited memory |
| **Knowing the user** | GST rules, eight languages, a simple mode, and staff who share one counter |

## How it was built

1. **Start from the shop.** I compared the billing apps shops already use and listed what a small counter needs.
2. **Small batches.** A few features at a time, each checked by the full test run and then by hand on a real phone.
3. **Write decisions down.** Each big choice has a short record: the problem, the decision and what it costs.
4. **Review, then fix.** Regular reviews of speed, security and ease of use produced lists of problems to work through.
5. **Keep main green.** The rule now: a change reaches the main branch only after every check passes.

I built it with [Claude Code](https://claude.com/claude-code), an AI coding assistant, which wrote much of the code. I chose
the features, set the quality rules, tested on real phones and decided what was good enough to keep.

## Testing

About 1,200 automated tests run for every pull request and every push to the main branch, along with lint, style checks
and a release build. Line coverage is 82%. Among them:

- thousands of random sales, edits, deletes and restarts, after which stock and balances must match a recount from scratch
- sync over a real socket, where a wrong code is refused and hostile data is rejected
- hundreds of random taps and odd text on the real screens
- a check that fails the build when one layer calls another it shouldn't

## Status and known limits

Version 3.1, not on the Play Store yet.

- Profit uses one average purchase cost per item over all its purchases, so when buying prices change, past profit
  changes too. This is the next thing to fix.
- The regional translations haven't been checked by native speakers.
- The automated tests run on a computer; checks on real phones are done by hand.

## The source code

I plan to release the app commercially, so its code is in a private repository. **If you are hiring, I'm happy to give you
access or walk you through it.** Contact details are on my CV.

## Copyright

© 2026 Hamiz Mohammed C. All rights reserved. This page, the film, the pictures and the demo are here to look at. They may
not be copied, reused or turned into another product without my written permission. See [LICENSE](LICENSE).
