package com.stockbook.app

import com.stockbook.app.data.sync.StaffInvite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StaffInviteTest {
    @Test fun qrTransfersOnlyTheAddressAndApprovedInvitation() {
        val invitation = "38ec11cf-6817-41b3-9670-7093da3ca422:73NTL4PL3UE4U8QPTWLF"
        assertEquals("192.168.1.8" to invitation, StaffInvite.decode(StaffInvite.encode("192.168.1.8", invitation)))
    }

    @Test fun unrelatedQrCannotBecomeStaffCredentials() {
        assertThrows(IllegalArgumentException::class.java) { StaffInvite.decode("https://example.com") }
        assertThrows(IllegalArgumentException::class.java) {
            StaffInvite.decode("SB-STAFF-QR-1|192.168.1.8|bad")
        }
    }
}
