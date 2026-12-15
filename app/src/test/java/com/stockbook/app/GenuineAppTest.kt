package com.stockbook.app

import com.stockbook.app.util.GenuineApp
import com.stockbook.app.util.GenuineApp.Installed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which installed apps are the maker's own: a changed copy has to be signed again, with another key. */
class GenuineAppTest {
    private val makersPc = "cc".repeat(32)
    private val upload = "aa".repeat(32)
    private val play = "dd".repeat(32)
    private val stranger = "bb".repeat(32)
    private val id = "com.stockbook.app"
    private val store = "com.android.vending"

    @Test fun appsSignedWithTheKeyOfTheBuildAreGenuine() {
        assertTrue("a trial copy before there is a release key", isGenuine(setOf(makersPc), ownKey = makersPc))
        assertTrue(isGenuine(setOf(upload), ownKey = upload))
        assertTrue("signed by Google Play", isGenuine(setOf(play), ownKey = upload, playKey = play))
    }

    @Test fun thePcKeyStopsCountingOnceThereIsAReleaseKey() {
        assertFalse(isGenuine(setOf(makersPc), ownKey = upload))
    }

    @Test fun beforePlaysKeyIsKnownTheAppFromGooglePlayIsGenuineByItsStore() {
        assertTrue(isGenuine(setOf(stranger), installer = store, ownKey = upload))
        assertFalse(
            "a copy under another name on Google Play",
            isGenuine(setOf(stranger), appId = "com.other.shop", installer = store, ownKey = upload),
        )
    }

    @Test fun onceGooglePlaysKeyIsKnownClaimingThePlayStoreIsNotEnough() {
        // A copy installed from a file can name the Play Store as its installer.
        assertFalse(isGenuine(setOf(stranger), installer = store, ownKey = upload, playKey = play))
    }

    @Test fun aCopySignedBySomeoneElseIsNot() {
        assertFalse(isGenuine(setOf(stranger), ownKey = upload))
        assertFalse("no key of our own at all", isGenuine(setOf(stranger), ownKey = ""))
        assertFalse("a blank key matches nothing", isGenuine(setOf(""), ownKey = ""))
    }

    @Test fun noWarningWithoutAReason() {
        assertTrue("the phone gave no certificate", isGenuine(emptySet(), ownKey = upload, playKey = play))
        assertTrue("a debug build", isGenuine(setOf(stranger), ownKey = GenuineApp.ANY_KEY))
    }

    private fun isGenuine(
        signers: Set<String>,
        appId: String = id,
        installer: String = "",
        ownKey: String,
        playKey: String = "",
    ) = GenuineApp.isGenuine(Installed(appId, signers, installer), ownKey, playKey)
}
