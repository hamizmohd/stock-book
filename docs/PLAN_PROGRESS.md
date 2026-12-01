# Progress: batch 3, quality list and the plan to 10

Started 1 Dec 2026. Order agreed with the owner: batch 3 features, then the quality list (docs/QUALITY.md), then the
plan to 10 (T1–T10, G1–G5, H1–H4, R1–R4), then one phone test and a push with the owner's consent.

| Part | Item | Status | Commit |
|---|---|---|---|
| Batch 3 | Party groups | Done | 958c958 |
| Batch 3 | Loans and fixed assets | Done | 958c958 |
| Batch 3 | Batch scan | Done | 958c958 |
| Batch 3 | More label kinds | Done | 958c958 |
| Batch 3 | Charts | Done | 958c958 |
| Batch 3 | Full check | Done: style, lint, builds pass; 8 test failures (labels button renamed, reorder subtitle untranslated) fixed in the quality branch | |
| Quality | A1–A9 quick fixes | Done (tests run with the next check) | |
| Quality | B10–B16 screens | Done (tests run with the next check) | |
| Quality | C17 dark mode | To do | |
| Plan | T1 bill numbers ≤ 16 characters | Written, testing | |
| Plan | T2 journal epoch (power cut) | Written, testing | |
| Plan | T3 HSN kept on bill lines | Written, testing | |
| Plan | T4 staff phone secrets out of backups | Written, testing | |
| Plan | T5 handshake deadline | Written, testing | |
| Plan | T6 PIN wait survives restart | Written, testing | |
| Plan | T7 off-phone backup folders | Written, testing | |
| Plan | T8 fingerprint warning | Written, testing | |
| Plan | T9 staff phone data encrypted | Written, testing | |
| Plan | T10 bill preview one at a time | Written, testing | |
| Plan | G1 GST rules test | Written (util/GstRulesTest) | |
| Plan | G2 e-invoice schema test | Written (util/EInvoiceSchemaTest, schema in test resources; checker in the test: a library was refused) | |
| Plan | G3 power cut at every step | Written (PowerCutTest, DiskWrite.powerCut) | |
| Plan | G4 sync with 3–5 phones | Written (MultiPhoneSyncTest) | |
| Plan | G5 emulator tests | Needs owner: new test libraries were refused | |
| Plan | H1 quantities as Long | Needs owner: thousandths break second units (docs/RELEASE_3_1.md) | |
| Plan | H2 split big files | To do | |
| Plan | H3 shrink detekt baseline | To do | |
| Plan | H4 string resources (optional) | To do | |
| Plan | R1–R4 release, beta, targets, accessibility | R1 version 3.1 + release.yml done; R2–R4 owner (docs/RELEASE_3_1.md) | |
| End | Final full check and phone test | To do | |

## Where work stands (for picking up again)

- Code is in the git worktree `../StockBook-quality`, branch `feat/quality` (from `feat/batch-3`, 958c958); nothing
  of the quality pass or the plan is committed yet. `feat/batch-3` is committed (not pushed).
- Last test run: scratchpad `q_tests2.log`. Fixed since the first run: secrets file on close, one epoch per snapshot,
  translations (57 phrases), golden file re-recorded (reorder subtitle, e-invoice CGST/SGST exact halves).
- Next: check that run, fix what fails, ktlintFormat (MultiPhoneSyncTest when-blank-lines, EInvoiceSchemaTest long
  lines), run the new tests GstRulesTest / PowerCutTest / MultiPhoneSyncTest / EInvoiceSchemaTest, then H2 (split
  Pdf.kt with scratchpad h2.py; StaffLink.kt), H3 (a few baseline entries), commit per part, full check,
  CHANGELOG "Unreleased" → "3.1", README test count, phone test on the Vivo, ask to push.
