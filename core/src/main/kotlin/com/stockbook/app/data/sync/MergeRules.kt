package com.stockbook.app.data.sync

/**
 * Which edit wins when two phones changed the same record: the rules of the sync merge, as pure functions over
 * stamps and texts, so they are the same on every phone and can be tested (and later moved to :core) on their own.
 *
 * A stamp is the hybrid-clock time of the edit ([HybridClock]). "Local" is the newer of this phone's last edit and
 * its last delete of the record.
 */
object MergeRules {
    /**
     * Whether a copy stamped [at] from another phone may replace this phone's record ([exists]) or bring it back
     * ([deletedAt]: when this phone deleted it, if it did). A newer stamp wins; a delete blocks older copies.
     * [force] (restoring everything from the main phone) always replaces.
     */
    fun mayReplace(at: Long, localAt: Long, deletedAt: Long?, exists: Boolean, force: Boolean): Boolean = when {
        force -> true
        exists -> at >= localAt
        else -> deletedAt == null || deletedAt < at
    }

    /**
     * Two phones edited a record with exactly the same stamp: both keep the copy whose text sorts higher, so they end
     * up the same (identical copies change nothing). The texts are only made when the stamps really tie.
     */
    fun tieKeepsMine(at: Long, localAt: Long, incoming: () -> String, mine: () -> String): Boolean =
        at == localAt && incoming() <= mine()

    /**
     * Whether a delete stamped [at] applies to a record last edited here at [editedAt] (on an exact tie it does) and
     * already deleted here at [deletedAt], if it was. An older delete arriving after a newer one changes nothing:
     * moving the delete's stamp back let an edit made between the two bring the record back on this phone only,
     * depending on the order the changes came in (found by SyncMergePropertyTest).
     */
    fun deleteApplies(at: Long, editedAt: Long?, force: Boolean, deletedAt: Long? = null): Boolean =
        force || (at >= (editedAt ?: -1) && at > (deletedAt ?: -1))
}
