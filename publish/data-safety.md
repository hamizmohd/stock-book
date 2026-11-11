# Play Console – Data safety answers

These match how the app works today (no server, no ads, no analytics). If you add Firebase, ads or a server later, update them.

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| Is all of the user data collected by your app encrypted in transit? | Not applicable (nothing is collected) |
| Do you provide a way for users to request that their data be deleted? | Not applicable; data is only on the device (uninstall deletes it) |

Why "No collection": Google's definition counts data sent **off the device to you or a third party**. Stock Book stores data on the phone.
Backups go to the user's own Google account via Android Backup, which Play does not count as collection by your app.
Feedback and error reports are sent by the user through WhatsApp or email of their choice.

### Permissions declaration
| Permission | Purpose shown to reviewers |
|---|---|
| CAMERA | Scan item barcodes; take item photos |
| BLUETOOTH_CONNECT (and BLUETOOTH on old Android) | Print receipts on a paired thermal printer |
| POST_NOTIFICATIONS | Low stock alerts |
| USE_BIOMETRIC | Optional fingerprint unlock |
| INTERNET | Optional sync between the shop's own phones over local Wi-Fi (phone to phone; no server) |

Sync note: data moves only between the user's own devices on their local network and never reaches the developer or a third party,
so it is not "collection" or "sharing" under Play's definitions. If you later add a cloud server, update these answers.
