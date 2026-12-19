package vn.tp.yue.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YuePlayerGuardTest {
    private val page = "https://phim.example.com.vn/xem/1"

    @Test fun siteKeepsCountrySecondLevel() {
        assertEquals("example.com.vn", YuePlayerGuard.siteOf("cdn.phim.example.com.vn"))
        assertEquals("example.co", YuePlayerGuard.siteOf("a.example.co"))
        assertEquals("example.com", YuePlayerGuard.siteOf("WWW.Example.com."))
        assertEquals("10.0.2.2", YuePlayerGuard.siteOf("10.0.2.2"))
        assertEquals("localhost", YuePlayerGuard.siteOf("localhost"))
    }

    @Test fun playerTapStopsOtherSitesOnly() {
        assertTrue(YuePlayerGuard.blocksNavigation(page, "https://bet.example.net/?r=1", 200))
        assertTrue(YuePlayerGuard.blocksNavigation(page, "https://bet.example.net/?r=1", 9_900))
        assertFalse(YuePlayerGuard.blocksNavigation(page, "https://bet.example.net/", 10_001))
        assertFalse(YuePlayerGuard.blocksNavigation(page, "https://www.example.com.vn/xem/2", 200))
    }

    @Test fun linkTapGoesToTheLinkOnly() {
        val link = "https://news.example.org/a"
        assertTrue(YuePlayerGuard.blocksLinkSwap(page, link, "https://bet.example.net/", 300))
        assertFalse(YuePlayerGuard.blocksLinkSwap(page, link, link, 300))
        assertFalse(YuePlayerGuard.blocksLinkSwap(page, link, "https://m.example.org/a", 300))
        assertFalse(YuePlayerGuard.blocksLinkSwap(page, "", "https://bet.example.net/", 300))
        assertFalse(YuePlayerGuard.blocksLinkSwap(page, link, "https://bet.example.net/", 3_000))
    }

    @Test fun extraWindowFromLinkTapBlocked() {
        val src = "https://motphimt.com/phim/abc/"
        val link = "https://motphimt.com/xem-phim/abc/tap-01/"
        assertTrue(YuePlayerGuard.blocksExtraWindow(src, link, "https://attacheatableoverlabor.com/2092831/", 150))
        assertTrue(YuePlayerGuard.blocksExtraWindow(src, link, "https://uplcm.com/4/7370944", 1_500))
        assertFalse(YuePlayerGuard.blocksExtraWindow(src, link, "https://motphimt.com/xem-phim/abc/tap-01/", 150))
        assertFalse(YuePlayerGuard.blocksExtraWindow(src, link, "https://accounts.google.com/o/oauth2/auth", 150))
        assertFalse(YuePlayerGuard.blocksExtraWindow(src, link, "https://uplcm.com/4/7370944", 2_600))
        assertFalse(YuePlayerGuard.blocksExtraWindow(src, "", "https://uplcm.com/4/7370944", 150))
        assertFalse(YuePlayerGuard.blocksExtraWindow(src, "https://github.com/org/repo", "https://github.com/org/repo/issues", 150))
    }

    @Test fun signInStaysAllowedButNotLookalikes() {
        assertFalse(YuePlayerGuard.blocksNavigation(page, "https://accounts.google.com/o/oauth2/auth", 200))
        assertFalse(YuePlayerGuard.blocksNavigation(page, "https://challenges.cloudflare.com/x", 200))
        assertTrue(YuePlayerGuard.blocksNavigation(page, "https://ads.example.net/login/oauth?x=accounts.google.com", 200))
        assertTrue(YuePlayerGuard.blocksNavigation(page, "https://accounts.google.com@ads.example.net/", 200))
    }

    @Test fun popDoors() {
        assertTrue(YuePlayerGuard.isPopDoor("https://a.com/pop?url=https%3A%2F%2Fb.com"))
        assertTrue(YuePlayerGuard.isPopDoor("https://a.com/x/popunder.php?id=1&to=b"))
        assertFalse(YuePlayerGuard.isPopDoor("https://a.com/pop"))
        assertFalse(YuePlayerGuard.isPopDoor("https://a.com/music/pop?page=2"))
        assertFalse(YuePlayerGuard.isPopDoor("https://a.com/popular?url=1"))
    }

    @Test fun popScripts() {
        assertTrue(YuePlayerGuard.isPopScript("https://q.example/ab/cd/ef/abcdef0123456789abcdef0123456789.js"))
        assertFalse(YuePlayerGuard.isPopScript("https://q.example/11/cd/ef/abcdef0123456789abcdef0123456789.js"))
        assertTrue(YuePlayerGuard.isPopScript("https://q.example/0123456789abcdef0123456789abcdef/invoke.js"))
        assertFalse(YuePlayerGuard.isPopScript("https://cdn.example/app.0123456789abcdef.js"))
    }

    @Test fun checkPages() {
        assertTrue(YuePageGuard.isCheckUrl("https://challenges.cloudflare.com/turnstile/v0/api.js"))
        assertTrue(YuePageGuard.isCheckUrl("https://newassets.hcaptcha.com/captcha/v1"))
        assertTrue(YuePageGuard.isCheckUrl("https://www.google.com/recaptcha/api2/anchor?k=1"))
        assertTrue(YuePageGuard.isCheckUrl("https://geo.captcha-delivery.com/captcha/"))
        assertFalse(YuePageGuard.isCheckUrl("https://www.google.com/search?q=recaptcha/"))
        assertFalse(YuePageGuard.isCheckUrl("https://nothcaptcha.com/"))
        assertFalse(YuePageGuard.isCheckUrl("https://ads.example/?x=challenges.cloudflare.com"))
    }

    @Test fun wrapKeepsScriptAndSkipsBlank() {
        assertEquals("", YuePageGuard.wrap(""))
        val w = YuePageGuard.wrap("window.a=1;")
        assertTrue(w.contains("window.a=1;") && w.trimEnd().endsWith("})();"))
    }

    @Test fun logDropsRepeatsAndStaysSmall() {
        YueNavigationLog.clear()
        repeat(3) { YueNavigationLog.add(YueNavigationLog.Kind.WINDOW, page, "https://b.com", YuePlayerGuard.Reason.PLAYER) }
        assertEquals(1, YueNavigationLog.recent().size)
        repeat(90) { YueNavigationLog.add(YueNavigationLog.Kind.PAGE, page, "https://b.com/$it") }
        assertEquals(60, YueNavigationLog.recent().size)
        assertEquals("https://b.com/89", YueNavigationLog.recent().first().url)
        YueNavigationLog.clear()
    }
}
