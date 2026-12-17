package com.stockbook.app

import java.net.ServerSocket

/**
 * [n] different ports free right now, for the sync tests' servers. A port picked from a fixed range could already be
 * taken: on GitHub's Linux machines those numbers are in the range handed out to outgoing connections (and two test
 * workers run side by side), so a staff-phone server once failed to start. The system picks free ones instead; all
 * are held open until every one is chosen, so no two are the same.
 */
fun freePorts(n: Int): List<Int> {
    val held = List(n) { ServerSocket(0) }
    return try {
        held.map { it.localPort }
    } finally {
        held.forEach { it.close() }
    }
}
