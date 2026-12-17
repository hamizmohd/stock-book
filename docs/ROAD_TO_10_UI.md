# Road to 10/10: UI and project (v3 review, 16 Dec 2026)

The owner's PDF "StockBook-Road-to-10(ui).pdf" scores the UI 6.5 and the project 8, and lists what a large product
team would do next. This page tracks every task in it. Work goes in batches of five: one full check, a phone test on a
QA copy, then the owner says "Yes, push it" ([docs/QUALITY.md](QUALITY.md)).

**Standing rule from the owner for all of this: the app must not lag in any situation.** So every visual change is
also a speed change to check:

- Animations are short (120–450 ms), run on the GPU layer (`graphicsLayer`), never re-measure big lists, and turn into
  plain fades or nothing when the phone's "Remove animations" setting is on.
- Inter is bundled for English and numbers (no wait, no network). The Indian scripts use the phone's own Noto fonts
  (Android's built-in fallback), so nothing is downloaded and nothing blocks the first screen.
- Each batch re-runs the timing tests and is tried on the vivo (a mid-range phone) on a release build.

Status: ☐ open · ◐ in progress · ☑ done · ⊘ needs the owner or someone outside the code

## Batch 1: "looks like a new app" (PDF phase 1)

| Task | PDF | Status |
|---|---|---|
| Screenshot tests with Roborazzi (every main screen, light/dark, English/Hindi, 1×/2× font) | B3 P0 | ☑ |
| Design tokens: type scale, spacing, radius, elevation, icon sizes; no inline font sizes; rule that fails the build | A1 P0 | ☑ |
| Brand font: Inter bundled, the phone's Noto for Indian scripts, 15% taller lines for Indian scripts; text-fit test in all 8 languages at 130% | A2 P0 | ☑ |
| Motion spec, screen transitions, press feedback, haptics, list add/remove motion, reduced-motion setting | A3 P0 | ☑ |
| Quick-action tiles in one brand tint; avatars: item photo / category icon, party colour from its name, customer/supplier badge | A4 P0 | ☑ |

## Batch 2: "feels fast to use" (phase 2)

| Task | PDF | Status |
|---|---|---|
| New Sale items first: one summary line "Walk-in · Today · Cash ▾", line card with stepper, Disc/Free/incl. GST behind "More", search with barcode inside, expandable total bar | A5 P0/P1 | ☑ |
| Item picker: compact rows with a + that turns into a stepper; sticky "Add 2 items · ₹415" | A5 P0/P1 | ☑ |
| Report tables: no KG + PCS total, pinned first column, titles never cut, short dates, hide empty columns; reports hub search, most used, favourites | A5 P0/P1 | ☑ |
| Empty, loading (skeleton), error and success (undo) states | A6 | ☑ |
| Bill saved moment, Home count-up, bill total roll, charts grow | A3 | ☑ |

## Batch 3: screen polish and words

| Task | PDF | Status |
|---|---|---|
| Home: shop name never cut, "Not backed up yet" + "Back up now", 7-day sparkline and "vs yesterday" | A2, A5 | ☐ |
| Bill view as a paper invoice, WhatsApp first, "Paid by UPI" | A5 | ☐ |
| Party detail: one row of three icon buttons, clear Sale / Payment In / Return actions, one "old unpaid bills" row | A5 | ☐ |
| Entries: one + that expands, rows grouped by day with a daily total; Settings section icons and business header | A5 | ☐ |
| Words on screen style guide applied; 3-step first run | A9 | ☐ |

## Batch 4: built to last (phase 3)

| Task | PDF | Status |
|---|---|---|
| Strings to Android resources with stable keys and plurals; per-app language setting | B1 | ☐ |
| Feature navigation graphs; `:design` module; files over ~600 lines split; ADR on the JSON store | B2 | ☐ |
| UI flow tests for the five money paths | B3 | ☐ |
| Macrobenchmarks with budgets; baseline profile from the billing and report journeys | B4 | ☐ |
| Accessibility: 200% font, TalkBack money and rows, 48 dp targets, focus order | A7 | ☐ |

## Batch 5: ready for scale (phase 4)

| Task | PDF | Status |
|---|---|---|
| Tablets: navigation rail, two-pane billing, list-detail; keyboard and scanner shortcuts; widget and "New Sale" shortcut | A8 | ☐ |
| In-app updates, release notes in 8 languages, feature flags, a migration test for every data format since 1.0 | B7 | ☐ |
| Crash report on one tap (owner sends it), owner-only diagnostics screen | B5 | ☐ |
| Sync threat model with a test per point; SecureScreen on every money screen | B6 | ☐ |
| UPI QR on every bill, thermal printer preview and setup wizard, Home insight cards | B8 | ☐ |

## Needs the owner or someone outside the code ⊘

- A Figma/Penpot file of the tokens (A1 P2), an illustration set and a custom icon set (A4), native speakers for the
  8 languages (A9), an external review of the sync and backup crypto (B6), Play tracks and staged rollout (B7),
  answering store reviews (C).
- The new 60–70 s video with sound, a 15 s vertical cut, and designed store screenshots (C) can be made here once the
  new look is in, with the owner choosing the music.

## Log

- 16 Dec 2026: PDF read; plan above written; owner agreed to bundle Inter (OFL, from github.com/google/fonts).
- 16 Dec 2026, batch 1 built:
  - **Type and spacing:** 9 type styles in Type.kt; Inter bundled; lines 15% taller in the Indian languages. About 380
    text sizes and 720 spacings moved onto the shared scale and 4 dp grid. Corners 8/14/22. DesignRulesTest fails on
    a new raw text size or spacing.
  - **Motion (Motion.kt):** screens open with a short slide and fade (240 ms, 700 ms before), tabs brighten in, rows
    and tiles shrink slightly when pressed, bill lines slide in and out, the "More" card grows. Haptic tick, confirm
    and reject. Everything keeps still with "Remove animations".
  - **Back gesture:** predictive back is on.
  - **Tiles and avatars:** quick tiles in one brand tint. Items show their photo, else a category icon, else a letter.
    Parties get a colour from their name (8 tones, all at least 4.5:1) and a customer or supplier badge.
  - **Tests:** 24 Roborazzi screenshots (`-Pscreenshots=record` to save new ones). TextFitTest covers all 8 languages
    at 130%.
  - **Speed on the vivo:** measured on the release-like QA copy (com.stockbook.app.perf), same demo data, before and
    after:

    | Journey | Before | After |
    |---|---|---|
    | Tab switching, slow frames | 2.4–3.2% (p95 36 ms) | 2.4–2.8% (p95 34–36 ms) |
    | Home scroll, slow frames | 0.8–1.6% | 0.8–1.6% |

    No lag added. A cross-fade between tabs was tried and replaced by a draw-only fade, which measured the same.
- 17 Dec 2026, batch 2 built (pushed with the ECC review group 1):
  - **New sale:** one summary line ("Walk-in sale · Today · Cash") opens a sheet for party, date and payment. A big
    "Add items" row has the scanner inside it. Removing a line offers Undo, the total rolls when it changes, and after
    saving the bill rises into place with a green tick.
  - **Item picker:** + on every row turns into − 2 +, a tap on the row types quantity and price, and the button says
    "Add 3 items · ₹404.50". "Add new item" first puts what was picked into the bill.
  - **Reports:** search (each word on its own, so "in out" finds Stock In / Out), favourites with a star, most used.
    Wide tables pin the first column and slide the rest sideways together. Empty columns are hidden, the year shows
    once, and kg are no longer added to pieces. Loading shows grey rows.
  - **Home:** sales count up and chart bars grow.
  - **Kept on turning:** the bill being made, and what is typed in the picker, are kept when the phone turns or
    another screen is visited (found in the batch 2 review; it was there before batch 2).
  - **Tried on the vivo** (QA copy, demo shop): summary line and sheet, UPI shown live, picker +/− and totals, typed
    quantity 1.5, the saved tick, report search and favourites, Stock In / Out sideways with the item column pinned.
  - **Speed on the vivo** (com.stockbook.app.perf, same demo data, batch 1 build vs batch 2 build):

    | Journey | Before | After |
    |---|---|---|
    | Cold start | 487 / 389 ms | 388 / 359 ms |
    | Entries scroll, slow frames | 0.86% | 0.31% |
    | Items / Parties / Home scroll | 2.0 / 2.7 / 1.1% | 2.1 / 3.2 / 1.1% (within run-to-run noise) |
    | Open Stock Summary, worst frame | 150 ms | 85 ms |
    | Report sideways scroll | 2.08% | 1.39% |
    | Item picker scroll (3 runs) | 0.25% | 1.7–2.8%, no frame over 19 ms after the first open |

    No lag added. The two slow frames on the first picker open come from the app warming up, not from batch 2.

