# Release 3.1 and the beta (plan step 5)

Step 5 of the plan is proof from real shops. The code parts are done; the rest needs the owner (a Play Console
account, the upload key, real shops). This page says what is ready and what to do.

## R1. Release 3.1

- Done: version 3.1 (versionCode 4); features frozen after this release until the beta has run.
- Done: `.github/workflows/release.yml` builds a signed bundle (.aab) when a tag `v3.1` is pushed, after the style
  checks, detekt and every test with the coverage gate. The upload key comes from four repository secrets
  (UPLOAD_KEYSTORE_BASE64, UPLOAD_STORE_PASSWORD, UPLOAD_KEY_ALIAS, UPLOAD_KEY_PASSWORD); it is never in the
  repository and is removed from the build machine afterwards.
- Owner: make the upload key once (publish/PUBLISHING.md), add the four secrets, push the tag, download the bundle
  from the workflow run and upload it in Play Console → Testing → Internal testing. Sending it to Play automatically
  needs a Play service account and a third-party action; left out on purpose until the owner wants it.

## R2. Closed beta

- 10 shops for 6 weeks, ideally of one kind (for example mobile phone shops), including at least two shops with
  several phones (one with full shop sync, one with linked staff phones) and one with a cheap phone with 2 GB of
  memory.
- Invite them through Play's closed testing track (a Google group or e-mail list).
- Every reported problem becomes an issue with a test (RegressionTest) before it is fixed.

## R3. Targets

| What | Target | Where to see it |
|---|---|---|
| Data lost or wrong invoice | none reported | the beta shops, the issue list |
| Crash-free users | above 99.8 % | Play Console → Android vitals |
| Freezes (ANRs) | below 0.2 % | Play Console → Android vitals |
| Cold start on a 2 GB phone with a year of data | under 1.5 s | a phone with the year-of-data test shop (StorageTest builds one); a Macrobenchmark module needs new test libraries and the owner's go-ahead |

## R4. Accessibility and support

- Tests already check every main screen at 200 % text size and colour contrast of 4.5 : 1 (AccessibilityTest,
  TextFitTest); the phone test of each release goes through the main flows with TalkBack.
- Support on WhatsApp in the shop's language: the owner chooses the number; the app's Help section can then link to
  it.

## Not done without the owner's go-ahead

- G5 (emulator tests in CI): needs Android's instrumented-test libraries (androidx.test runner, Gradle Managed
  Devices) added to the build. Adding new libraries was refused by the safety check for this session, so the owner
  decides.
- The e-invoice schema test uses a small checker written in the test instead of a JSON Schema library, for the same
  reason.
- H1 (quantities as whole thousandths): a piece sold out of a box of 12 is stored as 0.0833 box; rounding to
  thousandths (0.083) would make stock drift (twelve single pieces would add up to 0.996 boxes). Doing H1 safely
  means storing quantities in the smallest unit, a change to the data format and sync; the owner decides first.
