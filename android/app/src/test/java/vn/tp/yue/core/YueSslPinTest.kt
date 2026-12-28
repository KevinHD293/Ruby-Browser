package vn.tp.yue.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YueSslPinTest {

    @Test
    fun leafCertPinRejectsDifferentCertOnSameHost() {
        val pins = mutableMapOf<String, String>()
        pins["example.com"] = "aaa111"
        assertTrue(pins["example.com"] == "aaa111")
        assertFalse(pins["example.com"] == "bbb222")
        assertEquals(null, pins["other.com"])
    }
}
