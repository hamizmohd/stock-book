package com.stockbook.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keeps the layering rules of docs/ARCHITECTURE.md from slipping back. Plain file reading, no library.
 *
 * Screens (ui/) read their data from ViewModels and the app container, never from Db or Session (A7); helpers
 * (util/) and BillRules take what they need as parameters (A5); only the repositories, the sync code and the start-up
 * code hold the ShopState.Writer (A11); screens don't use the storage classes (A8).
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

    /**
     * Found on the vivo (7 December): a receipt PDF of only text and lines opened blank in Google Drive's viewer
     * until touched. Every PDF page starts through startWhitePage, which paints it white first.
     */
    @Test fun everyPdfPageStartsWhite() {
        val startsAPage = Regex("""startPage\(|PageInfo\.Builder""")
        val starters = offenders(kotlinFiles(src), startsAPage)
        assertEquals("start PDF pages with startWhitePage", listOf("util/PdfWriter.kt"), starters)
        val writer = code(File(src, "util/PdfWriter.kt").readText())
        assertEquals("only startWhitePage starts a page", 1, Regex("""startPage\(""").findAll(writer).count())
        val paintsWhite = Regex("""startPage\(.*\)\.also \{\s*it\.canvas\.drawRect""")
        assertTrue("startWhitePage paints the page first", paintsWhite.containsMatchIn(writer))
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
        val allowed = Regex("^data/(repo/.*|sync/.*|ShopState\\.kt|ShopData\\.kt|AppContainer\\.kt)$")
        val users = offenders(kotlinFiles(src), Regex("ShopState\\.Writer|\\.writer\\(\\)"))
        assertEquals(
            "only repositories, data/sync and the start-up code may change the records",
            emptyList<String>(),
            users.filterNot { allowed.matches(it) },
        )
    }

    private val callsDbOrSession = Regex("(?<!\\w)(Db|Session)\\.")

    @Test fun noScreenOrHelperCallsDbOrSession() {
        val files = kotlinFiles(File(src, "ui")) + kotlinFiles(File(src, "util")) + File(src, "MainActivity.kt")
        assertEquals(
            "screens take their data from a ViewModel or the app container; helpers take parameters",
            emptyList<String>(),
            offenders(files, callsDbOrSession),
        )
    }

    @Test fun screensDontUseTheStorageClasses() {
        val screens = kotlinFiles(File(src, "ui")).filterNot { it.name.contains("ViewModel") }
        assertEquals(emptyList<String>(), offenders(screens, Regex("import com\\.stockbook\\.app\\.data\\.storage\\.")))
    }

    /**
     * Background work runs in coroutines (A14): AppContainer's appScope, viewModelScope or Sync's IO scope. The only
     * threads made by hand are the journal writer (one, so writes stay in order) and the file reader's parse pool. The
     * Google Drive client is blocking I/O, always called on Dispatchers.IO, and waits between retries as Google asks:
     * that wait is its only sleep.
     */
    @Test fun noRawThreadsOutsideStorage() {
        val files = kotlinFiles(src).filterNot {
            rel(it).startsWith("data/storage/") || rel(it) == "data/cloud/DriveStore.kt"
        }
        assertEquals(
            "start work with a coroutine (appScope, viewModelScope) instead of a Thread",
            emptyList<String>(),
            offenders(files, Regex("(?<![\\w.])Thread\\s*[({]|\\.sleep\\(|CountDownLatch")),
        )
    }

    /** A8: the global Db and Session objects are gone; the app container owns the shop's data and who is logged in. */
    @Test fun theDbFacadeIsGone() {
        assertTrue("data/Db.kt is back", !File(src, "data/Db.kt").exists())
        assertEquals(
            "no global Db or Session object",
            emptyList<String>(),
            offenders(kotlinFiles(src), Regex("\\bobject\\s+(Db|Session)\\b")),
        )
    }

    @Test fun screensAndHelpersNeverHoldTheShopData() {
        val files = kotlinFiles(File(src, "ui")) + kotlinFiles(File(src, "util")) + File(src, "MainActivity.kt")
        assertEquals(
            "take ShopQueries, a repository or a host interface from the container instead",
            emptyList<String>(),
            offenders(files, Regex("\\bShopData\\b|container\\.data\\b")),
        )
    }

    /** A9: the business rules in :core compile without Android, Compose or the app. */
    @Test fun coreHasNoAndroidComposeOrAppImports() {
        val core = File("../core/src/main/kotlin")
        val forbidden = listOf("android", "androidx", "com.stockbook.app.ui", "com.stockbook.app.util")
        assertTrue("core source folder not found", core.isDirectory)
        val bad = core.walkTopDown().filter { it.isFile && it.extension == "kt" }.filter { f ->
            f.readLines().any { l -> forbidden.any { l.startsWith("import $it") } }
        }.map { it.name }.toList()
        assertEquals(emptyList<String>(), bad)
    }

    /**
     * Global objects may hold fixed values and helpers, not changing state: that belongs to an object the app
     * container owns (as ShopData, Session and SyncService are). The few start-up hooks below are the exceptions.
     */
    @Test fun noNewGlobalObjectHoldsChangingState() {
        val allowed = mapOf(
            "CrashLog" to "installs the crash handler once per process",
            "Display" to "formatting follows the shop's settings (set when the shop data is made)",
            "Photos" to "the photo folder (set when the shop data is made)",
            "StatementReader" to "the PDF text reader (set at start-up)",
        )
        val objectBlock =
            Regex("^object (\\w+)[^{]*\\{(.*?)^\\}", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        val state = Regex(
            "^    (@Volatile )?(private |internal )?(var |val \\w+ = (mutable|Concurrent|HashMap|AtomicInteger|" +
                "CoroutineScope|Semaphore))",
            RegexOption.MULTILINE,
        )
        val holders = kotlinFiles(src).flatMap { f ->
            objectBlock.findAll(f.readText()).filter { state.containsMatchIn(it.groupValues[2]) }
                .map { it.groupValues[1] }.toList()
        }
        assertEquals(
            "move the state into a class the app container makes",
            emptyList<String>(),
            holders.filterNot { it in allowed }.sorted(),
        )
    }

    @Test fun repositoriesNeverCallDbOrSession() {
        val files = kotlinFiles(File(src, "data/repo"))
        assertEquals(emptyList<String>(), offenders(files, Regex("(?<![\\w.])(Db|Session)\\.")))
    }
}
