package com.stockbook.app.data

import com.stockbook.app.data.storage.LinkSecrets
import com.stockbook.app.data.storage.ShopStorage
import com.stockbook.app.util.DeviceKey

/** Linked-phone secrets prepared off Main, separately from portable shop backups. */
class PreparedLinks internal constructor(internal val store: LinkSecrets, internal val values: Map<String, String>) {
    companion object {
        internal fun read(storage: ShopStorage, key: () -> DeviceKey?): PreparedLinks {
            val store = LinkSecrets(LinkSecrets.forDataDir(storage.dir), key)
            return PreparedLinks(store, store.read())
        }
    }
}
