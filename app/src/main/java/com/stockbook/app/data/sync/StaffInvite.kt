package com.stockbook.app.data.sync

import java.util.UUID

/** A camera-friendly transfer of the same short-lived invitation and local Wi-Fi address. */
object StaffInvite {
    private const val PREFIX = "SB-STAFF-QR-1"

    fun encode(address: String, invitation: String): String = "$PREFIX|$address|$invitation"

    fun decode(text: String): Pair<String, String> {
        val parts = text.trim().split('|')
        require(parts.size == 3 && parts[0] == PREFIX) { "Scan a StockBook staff invitation QR code" }
        require(parts[1].matches(Regex("[0-9A-Fa-f:.]{3,45}"))) { "Invalid owner phone address" }
        val credentials = parts[2].split(':')
        require(credentials.size == 2 && credentials[1].matches(Regex("[A-Z2-9]{20}"))) {
            "Invalid staff invitation"
        }
        UUID.fromString(credentials[0])
        return parts[1] to parts[2]
    }
}
