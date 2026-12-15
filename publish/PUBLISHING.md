# Publishing Stock Book on Google Play

Everything in the app is ready for Play. These steps need **you** (your Google account, money and passwords).

## 0. Decide the app ID (cannot change after publishing)
The app ID is `com.stockbook.app`. It may already be taken on Play. Pick your own, e.g. `com.yourname.stockbook`,
and change `applicationId` in `app/build.gradle.kts` before the first upload (the `namespace` can stay).

## 1. Create your upload key (once, keep it forever)
In a terminal inside the `StockBook` folder:

```
keytool -genkeypair -v -keystore stockbook-upload.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload
```

It asks for a password and your name. Then create `keystore.properties` next to `settings.gradle.kts`:

```
storeFile=stockbook-upload.jks
storePassword=YOUR_PASSWORD
keyAlias=upload
keyPassword=YOUR_PASSWORD
```

Both files are git-ignored. **Back them up** (pen drive + password manager). Losing them makes updates difficult.

## 2. Build the file Play wants
```
gradlew.bat bundleRelease
```
Upload `app/build/outputs/bundle/release/app-release.aab`. (`gradlew.bat assembleRelease` makes an APK for sharing directly with shops.)
Without `keystore.properties` the release build is left **unsigned** (`app-release-unsigned.apk`, which phones refuse to
install) instead of being signed with this PC's debug key, which could never be updated by the real key later.
Every new upload needs a higher `versionCode` in `app/build.gradle.kts`.
Before the first release, set the support email for problem and crash reports: `SUPPORT_EMAIL` in
`app/src/main/java/com/stockbook/app/ui/Feedback.kt`. While it is empty, the owner has to pick the app and the person
each time, so reports may not reach you. Every shop sees the address when they send a report.

### Copies of the app
- The app checks the key it is signed with (`util/GenuineApp.kt`). A copy somebody changed and signed again shows "This is
  not the original Stock Book" when it opens. It never locks a shop out of its records.
- **It is a warning, not protection.** Whoever changes the app can take the check out as well. It helps people who are
  handed a changed copy without knowing; it does not stop the person who made it.
- The key it expects is worked out while building, so nothing has to be typed in:
  - with `keystore.properties`: only the release (upload) key;
  - without it: this PC's debug key, so trial APKs signed with it count as original. The debug key has the well-known
    password `android`, so anyone who gets `%USERPROFILE%\.android\debug.keystore` can sign "original" trial copies:
    keep that file private, and stop handing out debug-signed APKs once the app is on Play. The PC key stops counting by
    itself as soon as `keystore.properties` exists.
- After the first upload, copy **App signing key certificate → SHA-256** from Play Console (Test and release → App
  integrity) into `keystore.properties` as `playKeySha256=AB:CD:...`. Until then, the app counts as original when the Play
  Store installed it, which a copy installed from a file can fake; with Play's key set, only the keys count.
- In Play Console, turn on **Automatic integrity protection** (Test and release → App integrity) when the first build is
  uploaded. This is the real protection: Google then stops changed copies and installs from outside Play.
- **Stock Book Pro** (docs/FREE_PRO.md): in Play Console, Monetise → Products → In-app products, create the one-time
  product `pro_lifetime` (India price ₹471, which is ₹399 + GST). Then copy Monetise → Licensing → **Base64-encoded RSA
  public key** into `keystore.properties` as `playLicenceKey=MIIB...` (one line), so the app trusts only purchases
  Google signed. Add your own Google account as a licence tester to buy it for free while testing.
- Never put the `.jks` files, `keystore.properties` or the source code in a public place. The GitHub repository must stay
  **private**.
- Nothing can stop somebody building a look-alike from what they see on screen. What protects the name is the copyright
  (LICENSE), a trademark for "Stock Book" if you register one, and Google's form for reporting copies on Play.

## 3. Play Console account
- https://play.google.com/console → pay the one-time US $25 fee, verify your identity.
- **Personal account:** Google requires a **closed test with at least 12 testers for 14 days** before you can publish to everyone.
  Use the shop test in `BETA-TESTING.md` for this: 5–10 shops + family/friends = 12+ testers.
- **Organisation account** (needs a D-U-N-S number) skips that rule.

## 4. Fill in the Play Console forms
| Form | What to use |
|---|---|
| Privacy policy URL | https://hamizmohd.github.io/privacy.html (source: `publish/site/`, published from the public repository hamizmohd/hamizmohd.github.io) |
| Financial features | Choose "My app doesn't provide any financial features" (it doesn't lend, hold or move money) |
| Data safety | Answers in `data-safety.md` |
| Content rating | Questionnaire: utility / business app, no violence, no user chat → rated "Everyone" |
| Target audience | 18+ (business users). Not designed for children |
| Ads | No ads |
| App category | Business |
| Store listing | Text in `store-listing.md`; icon, feature graphic and 8 screenshots are ready in `publish/store/` |
| Sensitive permissions | Camera (barcode + item photos), Bluetooth (receipt printer), notifications (low stock). No SMS, no contacts permission (the contact picker needs none) |

## 5. Release tracks
1. **Internal testing** – you + 1–2 people, check the install works.
2. **Closed testing** – the shop test (14 days, 12+ testers). Fix what they report, upload new versions.
3. **Production** – apply for production access in the Console after the closed test, then roll out (start with 20%).

## 6. After launch
- Watch **Android vitals** in Play Console for crashes.
- Reply to reviews; ask happy shops to rate (Settings → Rate Stock Book).
- Keep `targetSdk` up to date each year (Play requires the latest Android version within about a year).
