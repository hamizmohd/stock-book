package com.stockbook.app

import com.stockbook.app.util.GenuineApp
import com.stockbook.app.util.GenuineApp.Installed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which installed apps are the maker's own: a changed copy has to be signed again, with another key. */
class GenuineAppTest {
    private val makersPc = "9f4e9e999b3d62f8b5fc7ebedf5b96d30e1d4e791eb3ada3bdb63d4e7a736d8a"
    private val upload = "aa".repeat(32)
    private val stranger = "bb".repeat(32)
    private val id = "com.stockbook.app"

    @Test fun appsSignedByTheMakerAreGenuine() {
        assertTrue(GenuineApp.isGenuine(Installed(id, setOf(makersPc), ""), ""))
        assertTrue(GenuineApp.isGenuine(Installed(id, setOf(upload), ""), upload))
    }

    @Test fun theAppFromGooglePlayIsGenuineThoughGoogleSignsIt() {
        assertTrue(GenuineApp.isGenuine(Installed(id, setOf(stranger), "com.android.vending"), upload))
    }

    @Test fun aCopySignedBySomeoneElseIsNot() {
        assertFalse(GenuineApp.isGenuine(Installed(id, setOf(stranger), ""), upload))
        assertFalse("no key of our own yet", GenuineApp.isGenuine(Installed(id, setOf(stranger), ""), ""))
        assertFalse(
            "a copy under another name on Google Play",
            GenuineApp.isGenuine(Installed("com.other.shop", setOf(stranger), "com.android.vending"), upload),
        )
    }

    @Test fun noWarningWithoutAReason() {
        assertTrue("the phone gave no certificate", GenuineApp.isGenuine(Installed(id, emptySet(), ""), upload))
        assertTrue("a debug build", GenuineApp.isGenuine(Installed(id, setOf(stranger), ""), GenuineApp.ANY_KEY))
    }
}
