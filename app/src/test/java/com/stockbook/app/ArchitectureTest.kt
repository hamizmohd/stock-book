package com.stockbook.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keeps the layering rules of docs/ARCHITECTURE.md from slipping back. Plain file reading, no library.
 *
 * Today: nothing in util/ or BillRules calls Db (A5), and only the repositories, the sync code and the start-up code
 * hold the ShopState.Writer (A11). Screens still call Db and Session until they move to ViewModels (A7, A8); the
 * rules for ui/ are added then.
 */
class ArchitectureTest {
    private val src = File("src/main/java/com/stockbook/app")

    private fun kotlinFiles(dir: File) = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun rel(f: File) = f.relativeTo(src).invariantSeparatorsPath

    /** Code with comments and string contents removed, so a word in a comment or a message doesn't count. */
    private fun code(text: String): String = text
        .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("\"(?:\\\\.|[^\"\\\\])*\""), "\"\"")
        .lines().joinToString("\n") { it.substringBefore("//") }

    /** Files (relative paths) whose code contains [pattern]. */
    private fun offenders(files: List<File>, pattern: Regex) =
        files.filter { pattern.containsMatchIn(code(it.readText())) }.map(::rel)

    // Also catches a fully qualified com.stockbook.app.data.Db.x
    private val callsDb = Regex("(?<!\\w)Db\\.")

    @Test fun theCheckerSeesACallButNotAComment() {
        assertTrue(callsDb.containsMatchIn(code("val x = Db.items")))
        assertTrue(!callsDb.containsMatchIn(code("// Db.items\nval s = \"Db.items\"\n/* Db.x */")))
        assertTrue(!callsDb.containsMatchIn(code("val q = shop.queries // not Db.queries")))
    }

    @Test fun nothingInUtilOrBillRulesCallsDb() {
        assertTrue("source folder not found: run from the app module", src.isDirectory)
        val files = kotlinFiles(File(src, "util")) + File(src, "data/BillRules.kt")
        assertEquals(
            "these call Db; take a ShopQueries or a repository instead",
            emptyList<String>(),
            offenders(files, callsDb),
        )
    }

    @Test fun onlyRepositoriesSyncAndStartUpHoldTheShopStateWriter() {
        val allowed = Regex("^data/(repo/.*|sync/.*|ShopState\\.kt|Db\\.kt|AppContainer\\.kt)$")
        val users = offenders(kotlinFiles(src), Regex("ShopState\\.Writer|\\.writer\\(\\)"))
        assertEquals(
            "only repositories, data/sync and the start-up code may change the records",
            emptyList<String>(),
            users.filterNot { allowed.matches(it) },
        )
    }

    /** Screens that already read one UiState from a ViewModel (A7); add each screen here as it moves. */
    private val screensOnViewModels = listOf(
        "ui/Accounts.kt",
        "ui/AccountsViewModel.kt",
        "ui/ReportsUi.kt",
        "ui/ReportViewModel.kt",
        "ui/Ca.kt",
        "ui/CaViewModel.kt",
        "ui/Entries.kt",
        "ui/EntriesViewModel.kt",
        "ui/SyncScreen.kt",
        "ui/SyncViewModel.kt",
        "ui/Feedback.kt",
        "ui/BusinessSettings.kt",
        "ui/BusinessViewModel.kt",
        "ui/Tools.kt",
        "ui/ToolsViewModels.kt",
        "ui/EntryView.kt",
        "ui/EntryViewModel.kt",
        "ui/Parties.kt",
        "ui/PartyViewModels.kt",
        "ui/items/ItemsTab.kt",
        "ui/items/ItemEditScreen.kt",
        "ui/ItemViewModels.kt",
        "ui/bank/BankRecoScreen.kt",
        "ui/bank/BankLineCards.kt",
        "ui/bank/MappingDialog.kt",
        "ui/BankRecoViewModel.kt",
        "ui/home/HomeScreen.kt",
        "ui/home/StockTab.kt",
        "ui/home/Dashboard.kt",
        "ui/home/GettingStarted.kt",
        "ui/HomeViewModel.kt",
        "ui/ItemDetail.kt",
        "ui/ItemDetailViewModels.kt",
        "ui/money/CashBankScreen.kt",
        "ui/money/StaffScreen.kt",
        "ui/money/LockScreen.kt",
        "ui/MoneyViewModels.kt",
        "ui/settings/SettingsTab.kt",
        "ui/settings/SettingsDialogs.kt",
        "ui/SettingsViewModel.kt",
    )

    @Test fun screensOnViewModelsNeverCallDbOrSession() {
        val files = screensOnViewModels.map { File(src, it) }
        files.forEach { assertTrue("missing: $it", it.isFile) }
        assertEquals(emptyList<String>(), offenders(files, Regex("(?<!\\w)(Db|Session)\\.")))
    }

    @Test fun repositoriesNeverCallDbOrSession() {
        val files = kotlinFiles(File(src, "data/repo"))
        assertEquals(emptyList<String>(), offenders(files, Regex("(?<![\\w.])(Db|Session)\\.")))
    }
}
