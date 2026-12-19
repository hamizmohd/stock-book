# Shop assistant ("Ask StockBook"): plan, 17 Dec 2026

The owner wants an assistant inside StockBook that works offline with no AI company, no API key and no big AI model.
This page is the plan. It was designed by ECC's code-architect agent from the real code, then checked by hand.
Batches A, B and C were saved on `feat/assistant` before the continuation. On 18 December the unfinished help
and translations were checkpointed as `97c0892`, and the report-permission fix was merged as `9ab79e6` without
dropping assistant report date ranges. The continuation fixes help matching, help-route permissions and completed
chat-history trimming, and adds editable system voice input. The final validation and phone acceptance are in progress;
implementation alone is not completion.

## What the owner gets

- A bar at the top of the Stock tab: **"Ask StockBook…"** with a mic button.
- The owner types or says a question in any of the 8 languages or in Hinglish: "aaj kitna becha?", "who owes me money?",
  "kaunsa maal khatam ho raha hai", "Ramesh ka bill banao", "last month profit", "cash kitna hai", "rice ka stock".
- The screen is a chat: the owner's question on the right, the assistant's reply on the left as a written
  sentence with the exact figure, worked out by the same code as Home and Reports, so its figures can be compared directly with those screens. It can still misunderstand a question.
  Example: **"You sold ₹10,200 today in 14 bills."**, the dates under it, and an "Open report" button.
- A command answers "Ready to make a new bill for Ramesh." with a **Start sale** button; the tap opens the right
  screen already filled in. Nothing opens or saves by itself: the owner still checks and saves. A payment's amount
  is said back ("You said ₹500…") but not yet filled into the form.
- If it isn't sure, it asks ("Which Ramesh? Ramesh Kumar · Ramesh Traders"). If it doesn't understand, it says so
  and offers 3 questions it can answer.
- Staff see only what their role already shows them. A sales operator asking "profit?" gets "Your role can't see
  this", with no figure.
- Question parsing and shop answers run on this phone without an AI API or model download. The phone's optional
  speech service handles voice input and may use the network; the input bar explains this. Recognized text stays
  editable until Send is tapped. A 2 GB physical-phone acceptance check is still required; no universal speed promise
  follows from the PC checks.

## How it works (short)

There is no AI model. The assistant reads the question with word lists and fuzzy matching, in four steps:

1. **Clean up the text:** lowercase, Indian digits to 0-9, drop "?", even out spellings (kitnaa = kitna) using the
   item search's `fold`.
2. **Find the pieces:** the period (aaj, kal, is hafte, pichle mahine, today, this month… in all 8 languages), an
   amount ("5 hazar", "2 lakh"), a party name and an item name.
3. **Pick the question** with the best keyword score (sale, owes, stock, profit, cash…). The closest one only counts
   if it is clearly ahead.
4. **Answer** from the app's existing figures, checking the role first, or open the screen.

Every answer starts by saying what it understood (the question, the dates, the party or item), so a wrong match can
never pass for a right one.

## What already exists (reused, not rewritten)

| Need | Existing code |
|---|---|
| Open screens | `Routes` in `MainActivity.kt:33-97`: `entryEdit(type, party=…)` `:46`, `itemDetail` `:36`, `partyDetail` `:45`, `report(key)` `:75` |
| Today's figures | `HomeViewModel.today()` `ui/HomeViewModel.kt:78`, `overdue()` `:95` |
| Any period | `Dashboard(shop, range)` `ui/home/Dashboard.kt:53-86` (sales, purchase, profit, stock value, low stock) |
| Balances, stock, cash | `ShopQueries`: `partyBalance(es)` `:267/:300`, `stockOf` `:252`, `reorderList` `:183`, `expiringBatches` `:260`, `accountBalance` `:351` (saved per data change) |
| Reports | `buildReport(shop, key, range, label)` `util/Reports.kt:114`, 21 report kinds |
| Periods | `enum class Period` `util/Format.kt:90` (today, yesterday, week, month, last month, year) |
| Fuzzy item search in 8 scripts | `ItemSearch` in core (`Query.score`, `fold` `:92`, word groups `:149`) |
| Roles | `AccessPolicy` core `rules/AccessPolicy.kt`: `canSeeMoney`, `canSeeCost`, `canSeeReports`, `canCreate`, `hidesBalance` |
| Work off the main thread | `onShopSnapshot { }` `data/ledger/ShopSnapshot.kt:8` |

**New:** the question reader, a fuzzy party search (today's party search is a plain "contains"), the word lists, an
optional period on the report route (today a report always opens on "This month", `ReportViewModel.kt:59`), and voice
input (the app has none).

## Files

**Core** (`core/.../data/assistant/`, plain Kotlin, no Android, so `ArchitectureTest` keeps it clean):

- `Intents.kt`: `AssistantIntent` and `Understood`
- `Normalizer.kt`: text clean-up
- `Lexicon.kt`: word lists per question and language
- `SlotFinder.kt`: finds the period, amount, party and item
- `PartySearch.kt`: fuzzy party matching
- `IntentParser.kt`: picks the question

**App** (`ui/assistant/`):

- `AssistantViewModel.kt`
- `AssistantScreen.kt`
- `AssistantAnswerer.kt`: question → existing figure → card, with the role checked on every answer
- `AssistantActions.kt`: question → route
- `VoiceInput.kt`: Android's own speech screen (`RecognizerIntent`, prefer offline), so the app needs no microphone
  permission. The mic is hidden when the phone has no recognizer.

**Touched:**

- `MainActivity.kt`: the new route, plus `?period=` on `report/{key}`
- `ReportViewModel.kt`: reads that period
- `StockTab.kt`: the bar
- the 7 language files: the screen's own words

## The first 20 questions

| # | Question | Answered by | Who can see it |
|---|---|---|---|
| 1 | Sales in a period | `today()` / `Dashboard.sales` | as on Home for that role |
| 2 | Number of bills | `today()` | as on Home |
| 3 | Who owes me | `partyBalances()`, customers | `canSeeMoney` |
| 4 | How much does X owe | `partyBalance(p)` | `canSeeMoney`, and not `hidesBalance(p)` |
| 5 | Low stock | `Dashboard.low` | all |
| 6 | Stock of an item | `stockOf(id)` | all |
| 7 | Cash in hand | `accountBalance`, cash | `canSeeMoney` |
| 8 | Bank balance | `accountBalance`, bank | `canSeeMoney` |
| 9 | Profit in a period | `Dashboard.profit` | `canSeeMoney` and `canSeeCost` |
| 10 | Expenses in a period | expenses report | `canSeeMoney` |
| 11 | Purchases in a period | `Dashboard.purchase` | `canSeeCost` |
| 12 | What to reorder | `reorderList()` | `canSeeCost` |
| 13 | Expiring items | `expiringBatches(days)` | all |
| 14 | Overdue bills | `overdue()` | `canSeeMoney` |
| 15 | Whom I owe (suppliers) | `partyBalances()`, suppliers | `canSeeCost` |
| 16 | New sale for X | `Routes.entryEdit(SALE, party)` | `canCreate(SALE)` |
| 17 | Receive payment from X | `Routes.entryEdit(PAYMENT_IN, party)` | `canCreate(PAYMENT_IN)` |
| 18 | Open party X / item Y | `partyDetail` / `itemDetail` | all |
| 19 | Best-selling items | item-wise report | `canSeeReports` |
| 20 | Stock value | `Dashboard.stockValue` | `canSeeCost` |

Rule: the assistant never shows a role more than that role's own screens already show. A test checks every question
against every role.

## Speed (the owner's no-lag rule)

- Reading a question takes under 5 ms. The word lists are built once, the fuzzy checks run only on the words typed,
  and typo checks only on words of 5+ letters (as in item search).
- Answers come from the figures the app already keeps per data change, worked out with `onShopSnapshot`, never by
  scanning all bills on the main thread.
- Nothing runs per letter typed: only on Enter or when voice finishes.
- Each test batch ends with the usual before/after speed check on the vivo with a release build.

## Tests

- **`IntentParserTest` (core):** about 40 real phrases per language × 8, plus 100 Hinglish ones, plus 50 that must
  not match (greetings, nonsense). It must get 95% of the table and 100% of the 20 main phrases, or the build fails.
- **Clean-up, piece-finding and party-search tests:**
  - period words in all 8 languages
  - "5 hazar", Devanagari digits
  - "ramesh" finding both Ramesh Kumar and Ramesh Traders
- **`AssistantAnswererTest` (app, `TestShop`):**
  - every figure equals the report's own figure
  - every question × every role; a role that can't see it gets no figure
- **Speed test (like `PinSpeedTest`):** 5,000 parties and 20,000 items. All 400 phrases median under 5 ms, worst under
  20 ms.
- **`TranslationsTest`:** covers the new screen words.

## Risks and how they are handled

- **Hinglish spellings vary** (kitna / kitnaa, becha / beche): spelling fold plus word-list variants plus a small
  typo allowance. Misses found in testing are added to the lists.
- **A party saved as "रमेश" while the owner types "Ramesh":** a small Latin-to-script list of the ~300 commonest
  names. If there's still no match, it says "I couldn't find that party", never a guess.
- **A wrong match on a money question:**
  - it never acts on a weak match
  - close matches give "Which one?"
  - every card says what it understood, with real dates, and has a "Not what I meant" button
- **Voice:** not always offline on every phone. It shows what it heard so the owner can fix it, and typing always
  works.

## Build order (batches of 5: full check, QA phone test, push)

Status: ☐ open · ◐ in progress · ☑ done

### Batch A: the question reader (core)

| Task | Status |
|---|---|
| `Intents.kt` and `Normalizer.kt` | ☑ done 17 Dec: 139 core tests, ktlint, detekt pass; 150/150 phrases (not committed) |
| `Lexicon.kt` for English, Hindi and Hinglish, with period words | ☑ done 17 Dec: 139 core tests, ktlint, detekt pass; 150/150 phrases (not committed) |
| `SlotFinder.kt` (period, amount, party, item) | ☑ done 17 Dec: 139 core tests, ktlint, detekt pass; 150/150 phrases (not committed) |
| `PartySearch.kt` (fuzzy, "which one?" candidates) | ☑ done 17 Dec: 139 core tests, ktlint, detekt pass; 150/150 phrases (not committed) |
| `IntentParser.kt` and the phrase table test for these 3 | ☑ done 17 Dec: 139 core tests, ktlint, detekt pass; 150/150 phrases (not committed) |

### Batch B: all languages and answers

| Task | Status |
|---|---|
| Word lists for Marathi, Gujarati, Tamil, Telugu, Kannada and Malayalam, with tests | ☑ 17 Dec: `MoreLanguages.kt`, word starts for endings; `MoreLanguagesTest` 100% in all 6 languages |
| `AssistantAnswerer` for questions 1-8 | ☑ 17 Dec: `ui/assistant/AssistantAnswerer.kt` |
| Role tests (every question × every role) | ☑ 17 Dec: `AssistantAnswererTest` |
| `AssistantAnswerer` for questions 9-20 | ☑ 17 Dec |
| Speed test and the 95% accuracy gate | ☑ 17 Dec: items picked by word, not first letter; 5,000 parties + 20,000 items: median 0.1 ms, worst 31 ms; 150/150 phrases |

### Batch C: the screen

| Task | Status |
|---|---|
| `AssistantViewModel`, `AssistantScreen`, `Routes.ASSISTANT` | ☑ 17 Dec |
| `AssistantActions` and the `?period=` report argument | ☑ 17 Dec: `report/{key}?from=&to=`; a payment's amount is shown on the card, not yet filled into the form |
| "Ask StockBook…" bar on the Stock tab | ☑ 17 Dec |
| "Which one?" picker and "I didn't understand" with 3 suggestions | ☑ 17 Dec |
| Screen words in the 7 languages; TalkBack reads the answer card | ☑ 17 Dec: 28 phrases |
| Small talk: hi, thanks, bye, who are you, help, how are you, ok, in 8 languages (`SmallTalk.kt`) | ◐ 18 Dec: written, checks next |
| App help: 94 "how do I…?" topics checked against the screens, answered in the 8 languages, with a "Take me there" button for roles that may open the screen (`HelpSearch.kt`, `HelpTopics.kt`, `assistant/help_asks.txt`, made by a script from the help map) | ◐ 18 Dec: written, checks next |
| Chat rebuild: spoken replies (`AssistantReply.kt`, `FigureSentences.kt`), bubbles, input bar above the keyboard, last 20 questions kept | ◐ 17 Dec: written, 130 phrases in 7 languages, ECC Kotlin and accessibility reviews; checks and phone test next |

### Batch D: voice and real-phone polish

| Task | Status |
|---|---|
| `VoiceInput.kt` (system speech screen; no StockBook microphone permission; editable text) | ◐ 18 Dec: implemented; phone acceptance pending |
| Real phrases tried on the vivo and a 2 GB phone, in Hindi, Hinglish and 2 more languages | ☐ |
| Word-list fixes from that run | ☐ |
| Help line and a "Try asking" list | ☐ |
| Final full check | ☐ |

## Conversational question audit

The original matcher found the intended help topic for 18 of 94 independently worded English
shopkeeper scenarios. It returned no topic for 75 and selected the wrong topic once. All 94 features
now have a regression case that runs through the chat router. Additional cases cover alternate wording,
polite requests in Indian languages, misspellings, and purchase versus purchase return.
These are regression cases, not an estimate of accuracy on unseen customer questions.

Help search checks complete examples, then distinctive feature terms, then weighted example matches.
For English-letter typos it checks the surrounding words before choosing between similar spellings.
The spelling index applies only to help. Ledger lookups retain the submitted names and amounts.
Date-only follow-ups reuse the preceding report and its filters. An unsupported period prompts for dates.

- The spelling audit introduces a deletion, insertion, substitution or adjacent swap into an example
  for each topic. All 376 variants selected their original topic. All 4,427 stored examples also matched.
- On the Vivo, the two-year synthetic shop reported 323 sales totaling ₹13,41,503.89 for November 2026.
  An independent tally matched it, including 11 automatically generated recurring sales and their rounding.
- The four-year 144,000-bill stress test queried all-time sales, saved another bill, created and verified
  an encrypted backup, reopened encrypted storage and restored the backup in a 384 MB JVM heap.

## Continuation checks, 18 December

- Working files were copied outside the Git repository before editing and saved in a local checkpoint commit.
- Initial core run: **163 passed**. Help examples: **4,396 / 4,402** found their topic; six examples occur in two topics and
  are deliberately refused as ambiguous. Help lookup averaged **1.646 ms** on this PC.
- Parser large-shop check (5,000 parties, 20,000 items): **0.12 ms median, 32.70 ms worst** in the isolated core run.
  This passes the existing 50 ms test ceiling but misses the original plan's 20 ms worst-case goal. Parsing is off
  the UI thread; these are PC measurements, not Vivo frame measurements.
- Exact example matching and per-example weighted scoring replace topic-wide word matching, which incorrectly
  answered unrelated requests. Too little matching text and close scores are refused.
- Conversational openings are removed before matching any help topic. For example, “can you help me with”
  works for printers, stock, backups and billing. Bill settings has an overview and a role-checked link.
- A period-only follow-up can reuse the previous dated report and its item or party filters. The answer checks
  the current permissions and calculates the new period from the ledger.
- How-to questions about expenses now get instructions; “how much” / “how many” still request actual shop figures.
- Help's report buttons use `AccessPolicy.canOpenReport`, and unspecified screen permissions default to refusal.
- Voice input uses the Android activity-result flow, requests offline recognition, and catches an unavailable or
  blocked provider. Android documents that providers may use remote recognition and may ignore offline preference:
  [RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent).
- Full Android regression checks, coverage, both builds and separate-phone acceptance: **in progress**.
- No writes to the owner's phone package or shop data have been performed during this continuation.

## Offline conversation checks

- An explicit total without dates, such as "how much total purchase", asks for a period before calculating.
  The three buttons select all time, this month or last month. A typed reply such as "whole purchase"
  works too. A different question replaces the context. A dated request goes straight to the ledger.
- "Which stock is getting highest revenue?" uses the item-wise report's sales value after returns.
  This ranks by line value, before bill-level adjustments. The answer displays its reporting period.
- A request for several shop figures, such as "sales and purchases last month", checks permission
  for every measure before calculating. With no period, select a date range for the group. A reply
  such as "what about profit?" carries the previous period forward. A standalone total starts fresh.
- Select **More** in the feature overview to browse 94 topics in 11 categories. Buttons and typed
  labels resolve through the same role check. A reply like "the third one" selects a visible option.
- "Add money" asks where the money came from. A choice explains the workflow and any screen link
  checks role permissions. The assistant does not post a transaction.
- General questions offer a guided feature menu, daily use and data safety advice. There is no live
  release schedule. Typed questions are handled locally by rules and help articles. Unrecognized
  phrasing may need a reworded question.
- Regression fixtures live in `AssistantScreenTest`. They include a two-month purchase ledger,
  a revenue leader that sold fewer units, a restricted role and a change of subject.

## How ECC is used

| When | ECC agent | What for |
|---|---|---|
| Design (done, 17 Dec) | `code-architect` | This blueprint, from the real code |
| Each batch, before code | `tdd-guide` | Phrase tables and role tests written first |
| Each batch, after code | `kotlin-reviewer` | Real bugs, Compose and coroutine safety |
| Batches B and C | `security-reviewer` | No figure leaks to a role that can't see it |
| Batches B and D | `performance-optimizer` | The 5 ms budget, nothing heavy on the main thread |
| Batch C | `a11y-architect` | TalkBack, 48 dp targets, large fonts |

Not used: `/ecc:astra-review` and the `multi-*` commands. They send code to other AI companies.

## Choices for the owner

- **Name:** "Ask StockBook" (or the owner's choice).
- **Place: decided 17 Dec, a bar at the top of the Stock tab** (the first screen), with the mic button.
- **Later, optional:** a real small AI model download for owners with 4 GB+ phones, using this assistant to get the
  correct figures. Not part of this plan.
