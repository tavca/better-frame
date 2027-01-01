package io.github.tavca.betterframe.web

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class SiteIconTest {
    private val page = "https://example.com/dash/index.html".toHttpUrl()
    private fun icons(html: String) = SiteIcon.candidates(html, page).map { it.toString() }

    @Test
    fun theLargestIconComesFirstAndTheUsualOneLast() {
        val html = """
            <link rel="stylesheet" href="style.css">
            <link rel="shortcut icon" href="small.png">
            <link href='/big.png' sizes=192x192 rel=icon>
            <LINK REL="apple-touch-icon" HREF="touch.png?a=1&amp;b=2">
            <link rel="icon" href="vector.svg">
        """
        assertEquals(
            listOf(
                "https://example.com/big.png",
                "https://example.com/dash/touch.png?a=1&b=2",
                "https://example.com/dash/small.png",
                "https://example.com/favicon.ico",
            ),
            icons(html),
        )
    }

    @Test
    fun aPageWithoutIconsStillHasTheUsualOne() {
        assertEquals(listOf("https://example.com/favicon.ico"), icons("<html></html>"))
    }
}
