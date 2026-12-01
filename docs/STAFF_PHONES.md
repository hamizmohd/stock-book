# Linked staff phones

Staff use their own phone with the normal app (Home, Items, Parties, Entries…) and see only what their role
allows. The owner approves a phone once; it stays linked until the owner removes it. The staff phone keeps a
copy of the shop data its role may see, works when the owner phone is away, and swaps changes with the owner
phone whenever both are on the shop Wi-Fi.

This replaces the connected "staff workspace" (live cash sales only, access ending after 8 hours or a restart).

## Who is who

- **Owner phone**: the phone with the shop's full data. It approves staff phones, keeps the list of linked phones,
  checks every change a staff phone sends, and decides what each staff phone may see.
- **Staff phone**: a fresh install linked to one staff member. It can't become the owner, change settings, or link
  to another shop without being reset.

## Linking (once)

1. Owner: Staff & Roles → Staff phones → pick the staff member → "Confirm it's you" → a QR code (and a manual code)
   valid for 5 minutes, for one phone only.
2. Staff phone (fresh install): Settings → Sync shop phones → Use this as a staff phone → scan the QR code.
3. Over the encrypted staff connection (port 47652) the owner phone creates a **linked device** record (staff
   member, store, phone name, a new 32-character device secret) and sends back the device secret and the staff
   member's copy of the shop. The QR code is useless after that: later connections prove the device secret, which
   never appears on screen.

## Staying in step

- While both apps are open on the same Wi-Fi the staff phone syncs every minute and shortly after each change.
- The owner phone listens for staff phones whenever the app is open and at least one phone is linked.
- The exchange is the same change set as full shop sync (`docs/SYNC.md`), passed through two filters on the owner
  phone (`StaffLinkRules`):
  - **Incoming** (staff → owner): only records the staff member's role may create or change are kept. A bill must
    be a type the role may make, carry the staff member's id, and (for an existing bill) be one they made; items,
    categories and price lists need "manage items"; parties need "manage parties"; deletes need "delete". Stores,
    accounts, bank lines, staff and settings are never taken from a staff phone. Anything refused is sent back as
    the owner's copy (or a delete), so the staff phone undoes it.
  - **Outgoing** (owner → staff): no bank lines, no activity log, no other staff (only the staff member's own record,
    for the PIN on their phone), no account balances; without "see cost" no purchase prices or purchase bill amounts;
    without "see money" no expenses, other income or cash/bank transfers. Settings travel as a short list of bill
    and tax fields (business name, address, GSTIN, bill design…), never PINs, codes or backup keys.
- Bill numbers: each phone numbers its own bills in its own series (`Settings.deviceId`), so two phones never pick
  the same number.

## Removing

The owner removes a phone (or deletes / changes the staff member). The next time that phone connects it is told it
was removed and **wipes its copy** of the shop, going back to a fresh install. A phone that never reconnects keeps
its copy (it can't be wiped remotely); its data stops changing and it can't send anything to the owner again.

## On the staff phone

- The app opens on the staff member's PIN (their own staff PIN), never the owner's.
- Screens and buttons follow the role, as with a staff PIN on the owner's phone.
- No settings, staff, backup, restore or sync screens; a "Linked to <shop>" card shows the last sync and status.
- Changes made offline wait on the phone and go to the owner at the next sync.

## Limits

- Not a cloud: the staff phone and owner phone must be on the same Wi-Fi to swap changes.
- A removed phone that is never switched on again near the shop keeps the copy it had.
- Attendance and salaries stay on the owner phone: staff phones never receive or change them.
- When a staff member's role changes, their phone briefly holds its old copy and the new one together (the new copy
  is swapped in only when all of it has arrived). For four years of a busy shop that is about 300 MB for a moment.
- Stock and credit checks on a staff phone use its last copy; the owner phone takes the bill even if, meanwhile,
  another phone sold the last piece (stock can then go below zero, as with full shop sync).

## Secrets and backups

The device secrets (the owner phone's list and a staff phone's own) are kept apart from the shop's data in
`stockbook.links`, sealed with the phone's Android Keystore key (`business_links/<id>.links` for other businesses).
No backup, export or crash report contains them, and Google's backup and phone transfer leave the file out. A backup
restored on the phone that made it gets the secrets back from that file; restored on another phone, the shop keeps
its list of staff phones but each is linked again (Staff & roles → Staff phones) before it can sync. Data files from
older versions had the secrets inside; on the first start after the update they move to `stockbook.links` and the
data file is written again without them.

## Encrypted copy

A staff phone's copy of the shop is always encrypted (`stockbook.enc` and its journal), from the moment it joins (or
the first start after the update, for phones linked before). The data key is locked to the phone's Android Keystore
only: no password, and no other phone can open it (a Google backup of a staff phone is useless elsewhere). A phone
the owner removed is wiped when it next connects; one that never connects again keeps its encrypted copy, readable
only on that phone with the app.
