package com.stockbook.app

import com.stockbook.app.data.Role
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.assistant.HelpTopics
import com.stockbook.app.util.REPORT_KINDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Help must have a real answer and may only offer screens this role can open. */
@RunWith(RobolectricTestRunner::class)
class AssistantHelpTest {
    @Test fun inAppRestoreHelpUsesTheReviewedRestoreFlow() {
        assertEquals(Routes.CLOUD_BACKUP, HelpTopics.route("restore_new_phone"))
        assertTrue(HelpTopics.ALL.none { HelpTopics.route(it) == Routes.CLOUD_RESTORE })
    }

    @Test fun everySearchTopicHasAnAnswerAndEveryReportRouteExists() {
        val asks = com.stockbook.app.data.assistant.HelpAsks.ALL
        assertEquals(asks.keys, HelpTopics.ALL)
        val reports = REPORT_KINDS.map { it.key }.toSet()
        HelpTopics.ALL.forEach { topic ->
            assertNotNull(topic, HelpTopics.answer(topic))
            val route = HelpTopics.route(topic)
            if (route?.startsWith("report/") == true) {
                assertTrue("$topic: $route", route.substringAfter("report/") in reports)
            }
        }
    }

    @Test fun reportButtonsFollowTheSamePolicyAsTheReportScreenForEveryRole() {
        Role.entries.forEach { role ->
            val access = AccessPolicy(role)
            HelpTopics.ALL.forEach { topic ->
                val route = HelpTopics.route(topic)
                if (route?.startsWith("report/") == true) {
                    assertEquals(
                        "$role $topic", access.canOpenReport(route.substringAfter("report/")),
                        HelpTopics.mayOpen(topic, access),
                    )
                }
            }
        }
    }

    @Test fun settingsHelpCannotOfferStaffAnOwnerScreen() {
        val ownerOnly = listOf(
            "google_drive_backup", "restore_new_phone", "backup_password", "staff_roles",
            "multiple_businesses", "sync_two_phones", "bill_design_colour", "gst_setup",
        )
        Role.entries.forEach { role ->
            ownerOnly.forEach { topic ->
                assertEquals("$role $topic", role == Role.OWNER, HelpTopics.mayOpen(topic, AccessPolicy(role)))
            }
        }
        assertFalse(HelpTopics.mayOpen("unknown", AccessPolicy(Role.OWNER)))
    }
}
