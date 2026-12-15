package com.stockbook.app.data.billing

import android.app.Activity
import android.content.Context
import com.stockbook.app.data.storage.DiskWrite
import com.stockbook.app.util.DeviceKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.util.Base64

/**
 * Whether this phone has Stock Book Pro, and buying it (docs/FREE_PRO.md). Screens ask through ProGate, never through
 * Play Billing itself. Pro never changes what is stored: turning it off only stops making new Pro things.
 */
interface Entitlement {
    /** True once Pro is bought, or remembered from the last time Play said so. */
    val isPro: StateFlow<Boolean>

    /** Play's price for Pro as Play shows it (e.g. "₹471"), or null until Play has said. */
    val price: StateFlow<String?>

    /** True where buying is only pretend (debug and QA builds): Settings then offers a switch for both states. */
    val isTest: Boolean

    /** Opens Google Play's payment sheet for Pro over [activity]. */
    fun buy(activity: Activity)

    /** Asks Play again what this phone's Google account bought ("Restore purchase", and each time the app returns). */
    fun refresh()
}

/**
 * Pro without Google Play: tests, and debug and QA builds, where [set] stands in for buying and for a refund. With
 * [prefs] the choice is kept across restarts (the test switch in Settings → Stock Book Pro).
 */
class FakeEntitlement(isPro: Boolean, private val prefs: android.content.SharedPreferences? = null) : Entitlement {
    private val state = MutableStateFlow(prefs?.getBoolean(KEY, isPro) ?: isPro)
    override val isPro: StateFlow<Boolean> = state.asStateFlow()
    override val price: StateFlow<String?> = MutableStateFlow(com.stockbook.app.data.Pro.PRICE)
    override val isTest: Boolean = true

    /** Times [buy] was asked for (tests check that a free user's tap reached the payment sheet). */
    var buyRequests = 0
        private set

    override fun buy(activity: Activity) {
        buyRequests++
        set(true)
    }

    override fun refresh() = Unit

    /** Pro on (bought) or off (refunded). */
    fun set(on: Boolean) {
        state.value = on
        prefs?.edit()?.putBoolean(KEY, on)?.apply()
    }

    companion object {
        private const val KEY = "test_pro"

        /** The test switch's own settings file, apart from the shop's data and its backups. */
        fun kept(ctx: Context): FakeEntitlement =
            FakeEntitlement(false, ctx.getSharedPreferences("stockbook.protest", Context.MODE_PRIVATE))
    }
}

/**
 * "Pro: yes" and the purchase token, remembered for days without internet. The file is sealed with this phone's
 * Android Keystore key and kept in the folder Android never backs up, apart from the shop's data, so it is in no
 * backup, Drive copy or phone transfer; a copy of it opens on no other phone. Without a key nothing is kept.
 */
class ProCache(private val file: File, private val key: () -> DeviceKey?) {
    /** The purchase token kept on this phone, or null (none, or sealed on another phone). */
    fun token(): String? = runCatching {
        val text = file.readText()
        val k = key()
        // Anything else (no file, no key, unsealed, sealed on another phone, damaged) is no Pro.
        if (!text.startsWith(SEALED) || k == null) return@runCatching null
        val plain = k.unwrap(Base64.getDecoder().decode(text.removePrefix(SEALED).trim())) ?: return@runCatching null
        val o = JSONObject(String(plain))
        o.optString("token").takeIf { o.optBoolean("pro") && it.isNotEmpty() }
    }.getOrNull()

    /** Remembers that Pro was bought with [token]. */
    fun keep(token: String) {
        if (token == token()) return
        val k = key() ?: return
        val json = JSONObject().put("pro", true).put("token", token).toString()
        val sealed = runCatching { k.wrap(json.toByteArray()) }.getOrNull() ?: return
        file.parentFile?.mkdirs()
        DiskWrite.replace(file, SEALED + Base64.getEncoder().encodeToString(sealed))
    }

    /** Forgets Pro (Play said there is no purchase, or it was refunded). */
    fun clear() {
        file.delete()
    }

    companion object {
        private const val SEALED = "K1 "

        /** The phone's file: Android's no-backup folder, outside the shop's data folder. */
        fun on(ctx: Context, key: () -> DeviceKey?) = ProCache(File(ctx.noBackupFilesDir, "stockbook.pro"), key)
    }
}
