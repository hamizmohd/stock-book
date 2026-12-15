package com.stockbook.app

import com.stockbook.app.data.billing.FakeEntitlement
import com.stockbook.app.data.billing.ProCache
import com.stockbook.app.data.billing.PurchaseSignature
import com.stockbook.app.util.MemoryDeviceKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

/** Remembering Stock Book Pro on the phone, and trusting only purchases Google Play signed (docs/FREE_PRO.md). */
class ProPurchaseTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun theRememberedPurchaseOpensOnlyOnThisPhone() {
        val file = dir.newFile("stockbook.pro")
        val phone = MemoryDeviceKey()
        val cache = ProCache(file) { phone }
        assertNull(cache.token())
        cache.keep("token-123")
        assertEquals("token-123", cache.token())
        assertFalse("sealed, not readable in the file", file.readText().contains("token-123"))
        assertNull("a copy of the file on another phone is no Pro", ProCache(file) { MemoryDeviceKey() }.token())
        cache.clear()
        assertNull(cache.token())
    }

    @Test fun withoutThePhonesKeyNothingIsRemembered() {
        val file = dir.root.resolve("stockbook.pro")
        ProCache(file) { null }.keep("token-123")
        assertFalse(file.exists())
        file.writeText("P1 {\"pro\":true,\"token\":\"made-up\"}")
        assertNull("a hand-written file is no Pro", ProCache(file) { MemoryDeviceKey() }.token())
    }

    @Test fun onlyGooglesSignatureCounts() {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val licence = Base64.getEncoder().encodeToString(keys.public.encoded)
        val json = """{"productId":"pro_lifetime","purchaseState":0,"purchaseToken":"t"}"""
        val signed = Signature.getInstance("SHA1withRSA").run {
            initSign(keys.private)
            update(json.toByteArray())
            Base64.getEncoder().encodeToString(sign())
        }
        assertTrue(PurchaseSignature.valid(licence, json, signed))
        assertFalse("changed after signing", PurchaseSignature.valid(licence, json.replace("\"t\"", "\"u\""), signed))
        assertFalse("not a signature", PurchaseSignature.valid(licence, json, "bm9wZQ=="))
        assertFalse("not even Base64", PurchaseSignature.valid(licence, json, "%%%"))
        assertFalse("a broken licence key", PurchaseSignature.valid("bm9wZQ==", json, signed))
    }

    @Test fun theTestCopiesPretendToBuy() {
        val pro = FakeEntitlement(false)
        assertTrue(pro.isTest)
        assertFalse(pro.isPro.value)
        pro.refresh()
        assertFalse("asking again changes nothing", pro.isPro.value)
        pro.set(true)
        assertTrue(pro.isPro.value)
        pro.set(false)
        assertFalse("a refund turns Pro off", pro.isPro.value)
    }
}
