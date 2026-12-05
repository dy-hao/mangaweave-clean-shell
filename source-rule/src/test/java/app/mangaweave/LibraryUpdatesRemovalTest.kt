package app.mangaweave

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryUpdatesRemovalTest {
    private val libraryScreen = locateLibraryScreen()

    @Test
    fun libraryDoesNotContainShelfUpdateModule() {
        val source = libraryScreen.readText()
        listOf(
            "书架更新",
            "updates-header",
            "updates-footer",
            "ShelfUpdate",
            "UpdateRow",
            "UpdateFooter",
            "runBatch",
            "checkWork",
            "UPDATE_BATCH",
            "继续加载更新",
            "正在检查收藏作品",
        ).forEach { marker ->
            assertFalse("Shelf update module remains: $marker", source.contains(marker))
        }
    }

    @Test
    fun libraryCollectionAndLoadingRemain() {
        val source = libraryScreen.readText()
        assertTrue("Collection header was removed", source.contains("全部收藏"))
        assertTrue("Library grid was removed", source.contains("WorkCard("))
        assertTrue("First snapshot loading state was removed", source.contains("首次加载本地书架"))
        assertTrue("Empty library state was removed", source.contains("书架还是空的"))
    }

    private fun locateLibraryScreen(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (true) {
            val candidate = File(dir, "app/src/main/java/app/mangaweave/ui/screens/LibraryScreen.kt")
            if (candidate.isFile) return candidate
            dir = dir.parentFile ?: throw AssertionError("Could not locate LibraryScreen.kt")
        }
    }
}
