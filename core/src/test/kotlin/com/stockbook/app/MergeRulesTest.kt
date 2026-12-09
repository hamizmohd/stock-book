package com.stockbook.app

import com.stockbook.app.data.sync.MergeRules
import org.junit.Assert.*
import org.junit.Test

/** The sync merge's rules on plain numbers and texts: no testShop, no phones. */
class MergeRulesTest {
    @Test fun aNewerEditReplacesAnOlderOne() {
        assertTrue(MergeRules.mayReplace(at = 200, localAt = 100, deletedAt = null, exists = true, force = false))
        assertFalse(MergeRules.mayReplace(at = 100, localAt = 200, deletedAt = null, exists = true, force = false))
        assertTrue(
            "equal stamps go to the tie-break",
            MergeRules.mayReplace(150, 150, null, exists = true, force = false),
        )
    }

    @Test fun aDeleteBlocksOlderCopiesButNotNewerOnes() {
        assertFalse(MergeRules.mayReplace(at = 100, localAt = 200, deletedAt = 200, exists = false, force = false))
        assertFalse("a copy as old as the delete stays deleted", MergeRules.mayReplace(200, 200, 200, false, false))
        assertTrue("edited after the delete: it comes back", MergeRules.mayReplace(300, 200, 200, false, false))
        assertTrue("never seen here: it is added", MergeRules.mayReplace(5, -1, null, exists = false, force = false))
    }

    @Test fun forceAlwaysReplaces() {
        assertTrue(MergeRules.mayReplace(at = 1, localAt = 999, deletedAt = 999, exists = true, force = true))
        assertTrue(MergeRules.mayReplace(at = 1, localAt = 999, deletedAt = 999, exists = false, force = true))
        assertTrue(MergeRules.deleteApplies(at = 1, editedAt = 999, force = true))
    }

    @Test fun onAnExactTieTheHigherTextWinsOnBothPhones() {
        // phone A has "a", phone B has "b", both stamped 150
        assertTrue("A receives b: b wins, A takes it", !MergeRules.tieKeepsMine(150, 150, { "b" }, { "a" }))
        assertTrue("B receives a: B keeps b", MergeRules.tieKeepsMine(150, 150, { "a" }, { "b" }))
        assertTrue("identical copies change nothing", MergeRules.tieKeepsMine(150, 150, { "x" }, { "x" }))
    }

    @Test fun textsAreOnlyComparedOnARealTie() {
        var made = 0
        val text = {
            made++
            "x"
        }
        assertFalse(MergeRules.tieKeepsMine(200, 150, text, text))
        assertEquals("no texts made when the stamps differ", 0, made)
    }

    @Test fun aDeleteWinsAnExactTieButNotANewerEdit() {
        assertTrue(MergeRules.deleteApplies(at = 150, editedAt = 150, force = false))
        assertTrue(MergeRules.deleteApplies(at = 200, editedAt = 150, force = false))
        assertFalse(MergeRules.deleteApplies(at = 100, editedAt = 150, force = false))
        assertTrue("never edited here", MergeRules.deleteApplies(at = 1, editedAt = null, force = false))
    }

    /** Found by SyncMergePropertyTest: phones that got two deletes in a different order ended up disagreeing. */
    @Test fun anOlderDeleteNeverMovesANewerDeleteBack() {
        assertFalse(MergeRules.deleteApplies(at = 11, editedAt = null, force = false, deletedAt = 13))
        assertFalse("the same delete twice changes nothing", MergeRules.deleteApplies(13, null, false, deletedAt = 13))
        assertTrue(MergeRules.deleteApplies(at = 15, editedAt = null, force = false, deletedAt = 13))
        assertTrue("restoring from the main phone", MergeRules.deleteApplies(11, null, force = true, deletedAt = 13))
    }
}
