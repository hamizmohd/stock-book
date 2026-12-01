package com.stockbook.app.util

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * T10 (docs/PLAN_PROGRESS.md): typing quickly in Bill Settings started several bill previews that wrote the same PDF
 * file at once, and the screen flashed "Preview not available". Renders now run one at a time, each with its own
 * file, deleted afterwards. (Drawing the PDF itself is checked on a phone: Robolectric has no PDF writer.)
 */
class PreviewRenderTest {
    @Test fun severalRendersAtOnceEachSucceed() {
        val dir = Files.createTempDirectory("preview").toFile()
        val running = AtomicInteger()
        var most = 0
        val files = Collections.synchronizedList(ArrayList<java.io.File>())
        val results = Collections.synchronizedList(ArrayList<Int>())
        val threads = (1..8).map { n ->
            thread {
                results += OnePreviewAtATime.run(dir) { f ->
                    val now = running.incrementAndGet()
                    synchronized(this) { most = maxOf(most, now) }
                    f.writeText("render $n")
                    Thread.sleep(20)
                    check(f.readText() == "render $n") { "another render wrote this file" }
                    files += f
                    running.decrementAndGet()
                    n
                }
            }
        }
        threads.forEach { it.join() }
        assertEquals((1..8).toSet(), results.toSet())
        assertEquals("one at a time", 1, most)
        assertEquals("each its own file", 8, files.map { it.name }.toSet().size)
        assertTrue("and deleted afterwards", files.none { it.exists() })
    }
}
