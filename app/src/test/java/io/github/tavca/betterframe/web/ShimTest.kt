package io.github.tavca.betterframe.web

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Writes the injected JavaScript to build/shim, where it can be checked with a JavaScript engine. */
class ShimTest {
    @Test
    fun writesTheScripts() {
        val dir = File("build/shim").apply { mkdirs() }
        File(dir, "current.js").writeText(Shim.script())
        File(dir, "legacy.js").writeText(Shim.legacyScript("token-1"))
        File(dir, "user.js").writeText(Shim.userScript("window.ran = (window.ran || 0) + 1; // comment"))
        assertTrue(Shim.script().contains("betterframeready"))
    }
}
