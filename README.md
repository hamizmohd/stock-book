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

## The interesting engineering

| Problem | What I built |
|---|---|
| **A crash must not lose the books** | Each save adds only the changed records to a journal that is synced to disk, with a full snapshot swapped in now and then. In the film the app is force-stopped a moment after Save, and the bill is there when it opens again. |
| **Two phones, no server** | Phones sync directly over the shop's Wi-Fi with ECDH keys and AES-256-GCM. A hybrid logical clock decides which edit is newer, even when a phone's date is wrong. |
| **Money that adds up** | Bill amounts and balances are whole paise, never floating point, with one rounding rule everywhere. |
| **An assistant with no AI service** | Questions in eight languages, including Hindi typed in English letters, are read by rules on the phone. Shop data never leaves it. |
| **Big shops on small phones** | A test opens, saves, encrypts and restores four years of a busy shop (144,000 bills) in 384 MB of memory. |

More detail, with a diagram: **[ENGINEERING.md](ENGINEERING.md)**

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

Built with [Claude Code](https://claude.com/claude-code) as a coding assistant.

© 2026 Hamiz Mohammed C. All rights reserved.
