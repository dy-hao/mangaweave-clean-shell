package app.mangaweave

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Source-level contract for the app's cold-start splash: it must not hold the
 * final animated frame behind a data wait or add an exit animation.
 *
 * The app module has no unit-test source set in this project, so this small
 * resource/wiring contract lives in the runnable source-rule JVM test task.
 * Frame behavior is verified separately on AVD.
 */
class StartupSplashContractTest {

    private val projectRoot = locateProjectRoot()
    private val mainActivity = File(projectRoot, "app/src/main/java/app/mangaweave/MainActivity.kt")
    private val libraryScreen = File(projectRoot, "app/src/main/java/app/mangaweave/ui/screens/LibraryScreen.kt")
    private val splashXml = File(projectRoot, "app/src/main/res/drawable/avd_splash.xml")
    private val themes = listOf(
        "app/src/main/res/values/themes.xml",
        "app/src/main/res/values-night/themes.xml",
    ).map { File(projectRoot, it) }

    @Test
    fun splashHasNoDataKeepConditionOrCustomExitAnimation() {
        val source = mainActivity.readText()
        assertFalse("Splash must not wait for the library snapshot", source.contains("dataReady"))
        assertFalse("Splash must not use a data-driven keep condition", source.contains("dataReady"))
        assertFalse("Splash must not animate its exit", source.contains("view.animate()"))
        assertFalse("Splash exit duration constant should be gone", source.contains("EXIT_ANIM_MS"))
        if (source.contains("setOnExitAnimationListener")) {
            assertTrue("Exit listener should remove the splash immediately", source.contains("provider.remove()"))
        }
        assertFalse("No extra splash hold after entry", source.contains("MIN_SPLASH"))
    }

    @Test
    fun firstFrameHasLibraryLoadingState() {
        val activity = mainActivity.readText()
        assertTrue("First frame must be measured", activity.contains("startup.first_frame"))
        assertTrue("Library loading state must cover the first snapshot wait",
            libraryScreen.readText().contains("首次加载本地书架"))
    }

    @Test
    fun catAndDiscUseSeventyPercentAlphaFromFirstFrame() {
        val doc = parse(splashXml)
        val cat = namedNode(doc, "cat")
        assertEquals("cat starts fully transparent", "0", cat.getAttribute("android:alpha"))
        val disc = namedNode(doc, "disc", "path")
        assertEquals("disc starts fully transparent", "0", disc.getAttribute("android:fillAlpha"))

        val animations = doc.getElementsByTagName("objectAnimator")
        val catAlphaAnimations = buildList {
            for (i in 0 until animations.length) {
                val animation = animations.item(i) as Element
                if (animation.getAttribute("android:propertyName") == "alpha") add(animation)
            }
        }
        assertTrue("Cat should fade in from transparent", catAlphaAnimations.isNotEmpty())
        catAlphaAnimations.forEach { animation ->
            assertEquals("Cat alpha starts at zero", "0", animation.getAttribute("android:valueFrom"))
            assertEquals("Cat fades to 70%", "0.7", animation.getAttribute("android:valueTo"))
        }
        val discAlphaAnimations = buildList {
            for (i in 0 until animations.length) {
                val animation = animations.item(i) as Element
                if (animation.getAttribute("android:propertyName") == "fillAlpha") add(animation)
            }
        }
        assertTrue("Disc should fade in from transparent", discAlphaAnimations.isNotEmpty())
        discAlphaAnimations.forEach { animation ->
            assertEquals("Disc alpha starts at zero", "0", animation.getAttribute("android:valueFrom"))
            assertEquals("Disc fades to 70%", "0.7", animation.getAttribute("android:valueTo"))
        }
    }

    @Test
    fun splashDurationCoversOnlyEntryAnimation() {
        themes.forEach { file ->
            val text = file.readText()
            assertTrue("${file.path} must declare 500ms splash duration",
                text.contains("windowSplashScreenAnimationDuration\">500<"))
        }
        val doc = parse(splashXml)
        val animators = doc.getElementsByTagName("objectAnimator")
        var maxEnd = 0L
        for (i in 0 until animators.length) {
            val a = animators.item(i) as Element
            val offset = a.getAttribute("android:startOffset").toLongOrNull() ?: 0L
            val duration = a.getAttribute("android:duration").toLongOrNull() ?: 0L
            maxEnd = maxOf(maxEnd, offset + duration)
        }
        assertTrue("Entry animation should end by 500ms, was $maxEnd", maxEnd <= 500L)
    }

    @Test
    fun libraryShowsLoadingInsteadOfEmptyStateBeforeFirstSnapshot() {
        val source = libraryScreen.readText()
        assertTrue("Library must distinguish null first snapshot", source.contains("worksState == null"))
        assertTrue("First snapshot loading UI must exist", source.contains("首次加载本地书架"))
        assertTrue("Empty shelf must only render after snapshot arrives",
            source.contains("worksState != null && works.isEmpty()"))
    }

    private fun namedNode(doc: org.w3c.dom.Document, name: String, tag: String = "group"): Element {
        val nodes = doc.getElementsByTagName(tag)
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as Element
            if (element.getAttribute("android:name") == name) return element
        }
        throw AssertionError("Missing named $tag: $name")
    }

    private fun parse(file: File): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(file)
    }

    private fun locateProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (true) {
            if (File(dir, "app/build.gradle.kts").isFile) return dir
            dir = dir.parentFile ?: throw AssertionError("Could not locate project root from user.dir")
        }
    }
}
