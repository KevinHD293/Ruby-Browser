package vn.tp.yue.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YuePasswordVaultAuthTest {

    @Test
    fun supportsV1V2V3TokenFormatsOnly() {
        assertTrue(YuePasswordVault.isSupportedTokenFormat("v1:iv:ct"))
        assertTrue(YuePasswordVault.isSupportedTokenFormat("v2:iv:ct"))
        assertTrue(YuePasswordVault.isSupportedTokenFormat("v3:iv:ct"))
        assertFalse(YuePasswordVault.isSupportedTokenFormat("v4:iv:ct"))
        assertFalse(YuePasswordVault.isSupportedTokenFormat("v2::ct"))
        assertFalse(YuePasswordVault.isSupportedTokenFormat("plaintext"))
    }

    @Test
    fun generatesStrongPasswordWithAllClasses() {
        val pw = YuePasswordVault.generateStrongPassword(20)
        assertEquals(20, pw.length)
        assertTrue(pw.any { it.isUpperCase() })
        assertTrue(pw.any { it.isLowerCase() })
        assertTrue(pw.any { it.isDigit() })
        assertTrue(pw.any { !it.isLetterOrDigit() })
    }

    @Test
    fun exactHostMatchRejectsSubdomainSpoofing() {
        assertTrue(YuePasswordVault.isExactHostMatch("https://example.com/login", "example.com"))
        assertTrue(YuePasswordVault.isExactHostMatch("https://m.example.com/login", "m.example.com"))
        assertFalse(YuePasswordVault.isExactHostMatch("https://evil.example.com/login", "example.com"))
        assertFalse(YuePasswordVault.isExactHostMatch("https://example.com/login", "sub.example.com"))
    }
}
