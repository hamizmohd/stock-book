package com.stockbook.app.data.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.LinkedDevice
import com.stockbook.app.data.Role
import com.stockbook.app.data.Staff
import com.stockbook.app.data.StaffLink
import com.stockbook.app.data.newId
import com.stockbook.app.util.Sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** What linked staff phones need from the shop, on top of shop sync ([ShopData] provides it). Main thread. */
interface StaffLinkHost : SyncHost {
    /** The shop's staff members. */
    val staffMembers: List<Staff>

    /** The record [id] of [table] on this phone, or null. */
    fun recordOf(table: String, id: String): Any?

    /** The newest stamp this phone has for that record (edit or delete), or -1. */
    fun localStamp(table: String, id: String): Long

    /** Moves this phone's clock past [at]. */
    fun observeStamp(at: Long)

    /** Stamps the record as changed now and returns it as a change to send (a put, or a delete if missing). */
    fun restamp(table: String, id: String): JSONObject?

    /** Staff phone: replaces every record with [changes] from the owner phone, keeping this phone's settings. */
    fun replaceAllWith(changes: JSONObject)

    /** Staff phone: an empty copy of the shop to fill piece by piece off the main thread ([IncomingCopy]). */
    fun newCopy(): IncomingCopy

    /** Staff phone: replaces every record with the complete [copy], keeping this phone's settings. Main thread. */
    fun replaceAllWith(copy: IncomingCopy)

    /** Saves to storage now and throws if the write failed (the staff phone is told only after a safe save). */
    fun saveNow()
}
