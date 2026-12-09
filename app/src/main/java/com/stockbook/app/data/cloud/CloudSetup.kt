package com.stockbook.app.data.cloud

import com.stockbook.app.util.DeviceKey
import org.json.JSONObject
import java.io.File
import java.util.Base64

/**
 * Whether this phone backs up to Google Drive, and with which Google account; kept on the phone only, for every
 * business on it. The recovery code's key ([RecoveryCode.storedKey]) is kept locked with the phone's own [DeviceKey]:
 * with it, each copy also keeps the backup key in Drive locked with the code. A copy of this file on another phone
 * (it is not in Android's backup, but phones get cloned) can't open that key and just has none.
 *
 * Its folder also holds each business's [CloudState] ([stateFile]), so that Android's backup of the businesses'
 * folders never carries one to a new phone, where it would claim copies this phone never checked.
 */
class CloudSetup(private val dir: File, private val deviceKey: DeviceKey) {
    private val file = File(dir, FILE)

    /** The Google account copies go to; "" while Drive backup is off. */
    var account = ""
        private set

    /** The recovery code's stored key, or null if this phone has none (it was made on another phone, or never). */
    var recoveryKey: String? = null
        private set

    val on: Boolean get() = account.isNotBlank()

    init {
        runCatching { if (file.exists()) read(JSONObject(file.readText())) }
    }

    private fun read(o: JSONObject) {
        account = o.optString("account")
        recoveryKey = o.optString("recovery").takeIf { it.isNotBlank() }?.let { wrapped ->
            deviceKey.unwrap(Base64.getDecoder().decode(wrapped))?.toString(Charsets.UTF_8)
        }
    }

    /** Drive backup is on for [account]. */
    fun turnOn(account: String) {
        this.account = account
        save()
    }

    /** A new recovery code was made (the old one stops working once the next copy is in Drive). */
    fun keepRecovery(storedKey: String) {
        recoveryKey = storedKey
        save()
    }

    /** Off: no more copies from this phone (those in Drive stay unless the owner deletes them). */
    fun turnOff() {
        account = ""
        recoveryKey = null
        save()
    }

    /** Where business [biz]'s [CloudState] is kept. */
    fun stateFile(biz: String) = File(dir, "state-$biz.json")

    private fun save() {
        val wrapped = recoveryKey?.let { Base64.getEncoder().encodeToString(deviceKey.wrap(it.toByteArray())) }
        val o = JSONObject().put("account", account).put("recovery", wrapped.orEmpty())
        dir.mkdirs()
        val tmp = File(dir, "$FILE.new")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        private const val FILE = "setup.json"
    }
}
