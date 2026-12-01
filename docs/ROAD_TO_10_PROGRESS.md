# Road to 10: implementation record

Source: `Stock-Book-Road-to-10.pdf` supplied by the owner on 1 December 2026. The document describes a multi-month plan; this record distinguishes implementation from its stated acceptance checks. First shop type: **kirana / grocery**.

## Work in this branch

| Task | Implementation | Acceptance evidence | Status |
|---|---|---|---|
| F1 import parties | CSV, XLS and XLSX import; read-only preview of every row, validation, duplicate matching, opening balances, one reviewed save, sample template; bounded XLSX decompression | Six focused tests pass. On the Android test emulator, 500 XLSX rows previewed as 500 additions, saved in about 84 seconds including automation delays, and showed ₹6,17,280.00 (= 500 × ₹1,234.56). The total persisted after restarting the app. A physical-phone trial remains for the wider release check. | PDF acceptance passed on emulator |
| F7 archive items | Archive or restore from the item page; active list and bill picker exclude archived items; saved bills retain their lines; the repository refuses new bills containing an archived item | Focused ViewModel and picker tests prove hiding, restoring, stable old bills and refusal of modified new bills. Seven-language screen scan passes; a phone UI trial remains. | PDF logic check passed; phone UI pending |
| E7 problem report | Help > Send a problem report shares app version, phone model, Android version and any saved scrubbed crash/freeze trace; nothing is sent automatically | Crash/privacy test added. A crash on an Android test phone and the exact two-tap sharing path still need a manual trial. | In progress |

## Next checks and dependencies

- The full local CI-equivalent run passed Android lint and debug/release builds but reported one failure in the existing `HandshakeDeadlineTest.twoSlowConnectionsDontBlockThePhones` under heavy machine load. The run was interrupted after that failure. Both handshake tests passed when rerun alone; the six import tests, detekt, ktlint and large-shop follow-up tests also passed. The complete coverage gate still needs a clean rerun before a push.
- Repeat the import trial on a physical phone before release. The emulator trial used only a disposable shop and synthetic fixture; no owner's shop data was used.
- F2 needs genuine export files from Vyapar, myBillBook and Khatabook. The owner cannot obtain these now, so automatic recognition and the real-export acceptance check are blocked. Their column layouts and edge cases cannot be verified from guesses.
- F3, F4, B2, B9, S1, S3, S4, S6 and E3 are the remaining development tasks listed for phase 1. Start kirana/grocery setup with S1.
- E1, E5 and P3 need a decision on test-only Android libraries; E2 needs a migration decision; U1 needs the owner's Play Console account and upload key. U2, P2, E8, B8 and E5 need beta shops, language reviewers, a security reviewer, printers and a 2 GB phone.
- The new archive labels have provisional translations in all seven non-English phrase books. P2 still needs native-speaker review before release.
- A task is complete only when its PDF acceptance check passes. In particular, a 10/10 rating requires real shop results over six weeks and cannot be claimed from code or simulated tests.
