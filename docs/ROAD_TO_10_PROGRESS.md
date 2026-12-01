# Road to 10: implementation record

Source: `Stock-Book-Road-to-10.pdf` supplied by the owner on 1 December 2026. The document describes a multi-month plan; this record distinguishes implementation from its stated acceptance checks. First shop type: **kirana / grocery**.

## Work in this branch

| Task | Implementation | Acceptance evidence | Status |
|---|---|---|---|
| F1 import parties | CSV, XLS and XLSX import; read-only preview of every row, validation, duplicate matching, opening balances, one reviewed save, sample template | Automated CSV and XLSX cases with 500 parties and exact balances pass; Android UI import and a timed real-phone run are still required | In progress |

## Next checks and dependencies

- Run the full project check after F1 changes. Test the import file picker, preview, save, reopening the app, and balances on an Android phone or emulator. Time a 500-row XLSX import. Do not use the owner's real shop data for the trial.
- F2 needs genuine export files from Vyapar, myBillBook and Khatabook. The owner cannot obtain these now, so automatic recognition and the real-export acceptance check are blocked. Their column layouts and edge cases cannot be verified from guesses.
- F3, F4, F7, B2, B9, S1, S3, S4, S6, E3 and E7 are the remaining development tasks listed for phase 1. Start kirana/grocery setup with S1.
- E1, E5 and P3 need a decision on test-only Android libraries; E2 needs a migration decision; U1 needs the owner's Play Console account and upload key. U2, P2, E8, B8 and E5 need beta shops, language reviewers, a security reviewer, printers and a 2 GB phone.
- A task is complete only when its PDF acceptance check passes. In particular, a 10/10 rating requires real shop results over six weeks and cannot be claimed from code or simulated tests.
