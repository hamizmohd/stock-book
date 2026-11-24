package com.stockbook.app

import com.stockbook.app.util.safeFileName
import org.junit.Assert.assertEquals
import org.junit.Test

/** A bill's PDF is named after its number; numbers like GM/25-26/14 must not turn into folders. */
class SafeFileNameTest {
    @Test fun billNumbersMakeValidFileNames() {
        assertEquals("GM-25-26-14_20261124.pdf", safeFileName("GM/25-26/14_20261124.pdf"))
        assertEquals("S-1_x.pdf", safeFileName("S-1_x.pdf"))
        assertEquals("a-b-c-d-e-f-g-h-i", safeFileName("a\\b:c*d?e\"f<g>h|i"))
    }
}
