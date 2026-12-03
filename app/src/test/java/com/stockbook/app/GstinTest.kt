package com.stockbook.app

import com.stockbook.app.util.Gstin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GstinTest {
    @Test fun fiftyPublishedRealGstinsPass() {
        // Government of India, Detailed Agenda Note of the 30th GST Council meeting, Annexure I,
        // https://www.gstcouncil.gov.in/hi/node/3895 (taxpayer GSTIN table, pp. 114–121).
        val published = """
            30AABCA7589A1Z2
            37AALFB2410L1ZI
            18ACRPR4029F1Z9
            18AAKFB4943R2ZO
            18AAJFR0357A1ZH
            18AAGHA2038E1ZR
            18AHCPB5672J1ZA
            18AFQPP4004E1ZH
            18ADEPA7637A1ZZ
            18ABVPJ4928N1ZQ
            18AACFR3532L1Z2
            18AAACW1988L1ZP
            18AAACB3754B1Z3
            10ADBPA0921A1Z1
            10AOHPS3537H1Z2
            10AICPK8023D1Z0
            10AAACW1988L1Z5
            04AACCE4248H1ZW
            22AAXFS2085A1Z8
            22AMXPK0901H1Z7
            22AKNPJ4491R1ZG
            22AAMCS7467E1Z5
            22AAIHM4896E1Z2
            22AADCP0218M1ZP
            22AABFD7337E1ZW
            22AAACN4538P1Z9
            07AAACB3487H1ZO
            07AAACI6297A1ZP
            07AAACN4538P1Z1
            07AAAFK9068L1ZV
            07AAAFM7803M1Z4
            07AAAPK5454A1Z7
            07AABCI5529C1ZV
            07AACCP8575C1ZB
            07AACCR7039P1ZT
            07AADCA5784D1ZQ
            07AADCE2199Q1Z0
            07AADCH4732L1ZG
            07AAECA6421C1Z7
            07AAFPD0768D1Z4
            07AAGFG0382H1ZJ
            07AAGPG2423H1Z4
            07AAHCP8212F1ZI
            07AAHPJ5931E1ZV
            07AAIPA5183C1Z3
            07ABCFS2906A1ZP
            07ADVPD2028D1ZT
            07AFVPG8611D1ZD
            07AHDPG5705E1ZS
            07AHOPP7427K1ZO
        """.trimIndent().lines()
        assertEquals(50, published.distinct().size)
        published.forEach { assertNull("Published GSTIN $it", Gstin.problem(it)) }
    }

    @Test fun publishedGstinExamplesPass() {
        // These GSTINs appear in a Government of India PIB release (PRID 1952230).
        assertNull(Gstin.problem("27AKUPD0205A2ZR"))
        assertNull(Gstin.problem("27AAHHN6764P1ZA"))
        assertEquals("AKUPD0205A", Gstin.pan("27akupd0205a2zr"))
        assertEquals("Maharashtra", Gstin.state("27akupd0205a2zr"))
    }

    @Test fun invalidPartsHaveSpecificReasons() {
        assertNull(Gstin.problem(""))
        assertEquals("GSTIN must have 15 letters or digits.", Gstin.problem("27AKUPD0205A2Z"))
        assertEquals("GSTIN has an unknown state code.", Gstin.problem("00AKUPD0205A2ZR"))
        assertEquals("Check the PAN in the GSTIN.", Gstin.problem("27AKUPD02O5A2ZR"))
        assertEquals("GSTIN check digit does not match.", Gstin.problem("27AKUPD0205A2ZS"))
        assertNull(Gstin.pan("27AKUPD0205A2ZS"))
    }
}
