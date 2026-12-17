package vn.tp.yue.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YueNetBypassTest {
    private val set = setOf(".medium.com", "cdn.example.net")

    @Test fun wholeSiteCoversNamesBelowIt() {
        assertTrue(YueNetBypass.matches("medium.com", set))
        assertTrue(YueNetBypass.matches("A.B.Medium.com", set))
        assertFalse(YueNetBypass.matches("notmedium.com", set))
    }

    @Test fun singleHostCoversOnlyItself() {
        assertTrue(YueNetBypass.matches("cdn.example.net", set))
        assertFalse(YueNetBypass.matches("example.net", set))
        assertFalse(YueNetBypass.matches("a.cdn.example.net", set))
        assertFalse(YueNetBypass.matches("", set))
    }
}
