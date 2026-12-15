package com.stockbook.app.data.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Stock Book Pro from Google Play: one one-time product, [PRODUCT], checked on the phone with no server of our own.
 *
 * - Pro starts as the [cache] remembers it, so the app works offline for any time.
 * - A purchase counts only when Play says PURCHASED and, when the app has its Play licence key ([licenceKey]), its
 *   signature checks out. Every purchase is acknowledged at once: Google refunds one that isn't within 3 days.
 * - Only a successful answer from Play with no purchase (none, or refunded) turns Pro off; an error never does.
 */
class PlayEntitlement(ctx: Context, private val cache: ProCache, private val licenceKey: String) : Entitlement {
    private val pro = MutableStateFlow(cache.token() != null)
    override val isPro: StateFlow<Boolean> = pro.asStateFlow()
    private val shownPrice = MutableStateFlow<String?>(null)
    override val price: StateFlow<String?> = shownPrice.asStateFlow()
    override val isTest: Boolean = false

    @Volatile private var product: ProductDetails? = null

    private val client: BillingClient = BillingClient.newBuilder(ctx.applicationContext)
        .setListener { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) use(purchases) else afterFailedBuy(result)
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    init {
        connect { refresh() }
    }

    private fun connect(then: () -> Unit) {
        if (client.isReady) return then()
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) then()
            }

            // Play reconnects by itself (enableAutoServiceReconnection); Pro stays as it was meanwhile.
            override fun onBillingServiceDisconnected() = Unit
        })
    }

    override fun refresh() = connect {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        client.queryPurchasesAsync(params) { result, purchases ->
            // A failed question says nothing about the purchase: Pro stays as it was.
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                if (!use(purchases)) {
                    cache.clear()
                    pro.value = false
                }
            }
        }
        loadProduct {}
    }

    override fun buy(activity: Activity) = connect {
        loadProduct { details ->
            val offer = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details).build()
            val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(offer)).build()
            activity.runOnUiThread { client.launchBillingFlow(activity, params) }
        }
    }

    /** Pro's details from Play (its price, and what the payment sheet needs), asked once. */
    private fun loadProduct(then: (ProductDetails) -> Unit) {
        product?.let { return then(it) }
        val query = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT).setProductType(BillingClient.ProductType.INAPP).build()
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(query)).build()
        client.queryProductDetailsAsync(params) { result, details ->
            val found = details.productDetailsList.firstOrNull { it.productId == PRODUCT }
            if (result.responseCode == BillingClient.BillingResponseCode.OK && found != null) {
                product = found
                shownPrice.value = found.oneTimePurchaseOfferDetails?.formattedPrice
                then(found)
            }
        }
    }

    /** Takes Pro from [purchases] when one is genuine and paid; true when one was. */
    private fun use(purchases: List<Purchase>?): Boolean {
        val paid = purchases.orEmpty().firstOrNull { p ->
            PRODUCT in p.products && p.purchaseState == Purchase.PurchaseState.PURCHASED &&
                PurchaseSignature.valid(licenceKey, p.originalJson, p.signature)
        } ?: return false
        cache.keep(paid.purchaseToken)
        pro.value = true
        if (!paid.isAcknowledged) {
            val ack = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(paid.purchaseToken).build()
            client.acknowledgePurchase(ack) {}
        }
        return true
    }

    /** Bought earlier on this Google account: Play says so instead of selling it again. */
    private fun afterFailedBuy(result: BillingResult) {
        if (result.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) refresh()
    }

    companion object {
        /** The one-time product in Play Console. */
        const val PRODUCT = "pro_lifetime"
    }
}

/** Google Play's signature on a purchase, checked against the app's licence key (Play Console → Monetise → Licensing). */
object PurchaseSignature {
    /** True when [signature] is Play's for [json]; also true while the app has no [licenceKey] yet (debug, tests). */
    fun valid(licenceKey: String, json: String, signature: String): Boolean {
        if (licenceKey.isBlank()) return true
        return runCatching {
            val key = java.security.KeyFactory.getInstance("RSA")
                .generatePublic(java.security.spec.X509EncodedKeySpec(java.util.Base64.getDecoder().decode(licenceKey)))
            java.security.Signature.getInstance("SHA1withRSA").run {
                initVerify(key)
                update(json.toByteArray())
                verify(java.util.Base64.getDecoder().decode(signature))
            }
        }.getOrDefault(false)
    }
}
