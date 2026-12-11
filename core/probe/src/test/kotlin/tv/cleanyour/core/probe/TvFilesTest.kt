package tv.cleanyour.core.probe

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TvFilesTest {
    @Test fun listParsesFoldersFilesAndOddNames() {
        val out = """
            directory|4096|1733000000|/sdcard/Movies
            regular file|61000000|1712000000|/sdcard/Download/LionzTvmate.apk
            regular file|12|1712000000|/sdcard/a|b c.txt
        """.trimIndent()
        val list = TvFilesLines.parseList(out.lineSequence())
        assertEquals(listOf("Movies", "LionzTvmate.apk", "a|b c.txt").sorted(), list.map { it.name }.sorted())
        assertTrue(list.first { it.name == "Movies" }.folder)
        assertEquals(61000000L, list.first { it.name.endsWith(".apk") }.size)
    }

    @Test fun sizesAreBytes() {
        val m = TvFilesLines.parseSizes("1024\t/sdcard/Movies\n8\t/sdcard/.thumbnails".lineSequence())
        assertEquals(1024L * 1024, m["Movies"]); assertEquals(8L * 1024, m[".thumbnails"])
    }

    @Test fun breakdownReadsKindsAndApps() {
        val out = """
            App Size: 1500000000
            App Data Size: 400000000
            App Cache Size: 50000000
            Photos Size: 10
            Videos Size: 20
            Audio Size: 0
            Downloads Size: 70000000
            System Size: 3000000000
            Other Size: 5
            Package Names: ["com.a","com.b"]
            App Sizes: [100,900]
            App Data Sizes: [10,20]
            Cache Sizes: [1,2]
        """.trimIndent()
        val b = TvFilesLines.parseBreakdown(out.lineSequence())!!
        assertEquals(1500000000L, b.apps); assertEquals(3000000000L, b.system)
        assertEquals("com.b", b.perApp.first().pkg); assertEquals(922L, b.perApp.first().total)
    }

    @Test fun pathsAreGuarded() {
        assertFailsWith<IllegalArgumentException> { TvPath("/data") }
        assertFailsWith<IllegalArgumentException> { TvPath(TvPath.SHARED, listOf("..")) }
        assertFailsWith<IllegalArgumentException> { TvPath(TvPath.SHARED, listOf("a'b")) }
        assertTrue(TvPath(TvPath.SHARED, listOf("Download")).kept)
        assertTrue(TvPath(TvPath.SHARED, listOf("Android", "data")).kept)
        assertEquals("rm -rf -- '/sdcard/Download/x y.apk' && [ ! -e '/sdcard/Download/x y.apk' ]",
            TvFilesLines.remove(TvPath(TvPath.SHARED, listOf("Download", "x y.apk"))).text)
        assertFailsWith<IllegalArgumentException> { TvFilesLines.remove(TvPath(TvPath.SHARED, listOf("Download"))) }
    }
}
