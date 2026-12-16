package com.stockbook.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P4 "one design": every screen takes its corners, colours, buttons, list rows and dialogs from the shared pieces in
 * `ui/components` (Theme.kt and Design.kt), so no screen has a one-off style. A new screen that sets its own fails
 * here with the file and line to change.
 */
class DesignRulesTest {
    private val ui = File("src/main/java/com/stockbook/app/ui")
    private val shared = setOf("Theme.kt", "Design.kt", "Type.kt", "Motion.kt")

    /** Lines outside the shared files that match [rule], as "file:line: text". */
    private fun offenders(rule: Regex, allowed: Map<String, String> = emptyMap()): List<String> =
        ui.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name !in shared && it.name !in allowed }
            .flatMap { f ->
                f.readLines().mapIndexedNotNull { i, line ->
                    "${f.relativeTo(ui)}:${i + 1}: ${line.trim()}".takeIf { rule.containsMatchIn(line) }
                }
            }.toList()

    private fun assertNone(what: String, rule: Regex, allowed: Map<String, String> = emptyMap()) {
        val found = offenders(rule, allowed)
        assertTrue("$what:\n" + found.joinToString("\n"), found.isEmpty())
    }

    @Test fun theSourceFolderIsFound() {
        assertTrue(File(ui, "components/Design.kt").isFile)
    }

    @Test fun cornersComeFromTheFourSharedSizes() = assertNone(
        "Use Corners.Tag / Small / Card / Panel / Sheet, not a corner of your own",
        Regex("""RoundedCornerShape\("""),
    )

    @Test fun coloursComeFromTheTheme() = assertNone(
        "Name the colour in Theme.kt (it then works in both looks)",
        Regex("""Color\(0x"""),
        // Printed or shown to a customer: always on white paper, whatever the phone's look.
        allowed = mapOf(
            "UpiQrScreen.kt" to "the QR card a customer scans is always printed-style black on white",
            "SignaturePad.kt" to "a signature is drawn in ink on white paper, as on the printed bill",
            "BusinessSettings.kt" to "the bill colour swatches show the owner's own chosen colours",
        ),
    )

    @Test fun buttonsUseTheSharedStyles() = assertNone(
        "Use Button, OutlinedButton, TextButton or ToneButton as they are",
        Regex("""ButtonDefaults\.buttonColors|shape = CircleShape"""),
        allowed = mapOf("HomeScreen.kt" to "Home's round Sale / Purchase / More buttons are their own designed bar"),
    )

    @Test fun listScreensUseTheSharedRow() = assertNone(
        "Use ListRow (or Modifier.listCard) so every list looks like Items and Parties",
        Regex("""\bListItem\("""),
    )

    @Test fun addButtonsUseTheSharedOne() = assertNone(
        "Use AddFab for the floating button of a list screen",
        Regex("""\bExtendedFloatingActionButton\("""),
        allowed = mapOf("HomeScreen.kt" to "Home's Sale / Purchase / More bar is its own designed control"),
    )

    @Test fun dialogsKeepTheSharedLook() {
        // Theme.kt gives every dialog the same corners and colour; a dialog that sets its own drifts from the rest.
        val found = ui.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            val lines = f.readLines()
            lines.indices.filter { lines[it].contains("AlertDialog(") }.flatMap { start ->
                val end = (start + 1 until lines.size).firstOrNull {
                    lines[it].trimEnd() == lines[start].takeWhile { c -> c == ' ' } + ")"
                }
                    ?: start
                (start..end).filter { Regex("""^\s*(shape|containerColor) = """).containsMatchIn(lines[it]) }
                    .map { "${f.relativeTo(ui)}:${it + 1}: ${lines[it].trim()}" }
            }
        }.toList()
        assertEquals(emptyList<String>(), found)
    }

    @Test fun everyTextBoxHasTheSharedLook() {
        val found = ui.walkTopDown().filter { it.isFile && it.extension == "kt" }.mapNotNull { f ->
            val s = f.readText()
            val boxes = Regex("""\bOutlinedTextField\(""").findAll(s).count()
            val styled = Regex("""colors = fieldColors\(\)""").findAll(s).count()
            "${f.relativeTo(ui)}: $boxes text boxes, $styled with colors = fieldColors()".takeIf { boxes != styled }
        }.toList()
        assertEquals("Use Field, PickField or SearchBox, or pass colors = fieldColors()", emptyList<String>(), found)
    }

    @Test fun tickBoxesAreWholeRows() = assertNone(
        "Put Checkbox(checked, null) inside a Row with Modifier.checkRow, so TalkBack reads the row's words with the tick",
        Regex("""\bCheckbox\((?!.*, null)"""),
    )

    @Test fun chipIconsAreOneSize() =
        assertNone("Chip icons are 16 dp", Regex("""leadingIcon = \{ Icon\([^)]*Modifier\.size\((?!16\.dp)\d+\.dp\)"""))

    @Test fun textSizesComeFromTheTypeScale() = assertNone(
        "Use a style of SbType (Type.kt), not a text size of your own",
        Regex("""[0-9)]\.sp\b"""),
    )

    @Test fun spacesComeFromTheGrid() = assertNone(
        "Use a Space token (Type.kt) for padding and gaps above 2 dp, not a number of your own",
        Regex(
            """\b(padding|spacedBy|PaddingValues)\([^)]*\b([3-9]|[1-9][0-9]+)\.dp|""" +
                """Spacer\(Modifier\.(height|width)\(([3-9]|[1-9][0-9]+)\.dp""",
        ),
    )
}
