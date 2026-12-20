package vn.tp.yue.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YueSameOriginXhrBridgeTest {
    @Test fun normalDomainsDoNotUseXhrBridge() {
        assertFalse(YueSameOriginXhrBridge.shouldBridgeHost("www.instagram.com"))
        assertFalse(YueSameOriginXhrBridge.shouldBridgeHost("instagram.com"))
        assertFalse(YueSameOriginXhrBridge.shouldBridgeHost("www.facebook.com"))
        assertFalse(YueSameOriginXhrBridge.shouldBridgeHost("accounts.google.com"))
        assertFalse(YueSameOriginXhrBridge.shouldBridgeHost(""))
    }

    @Test fun ipLiteralHostsKeepXhrBridgeEnabled() {
        assertTrue(YueSameOriginXhrBridge.shouldBridgeHost("103.82.20.93"))
        assertTrue(YueSameOriginXhrBridge.shouldBridgeHost("127.0.0.1"))
        assertTrue(YueSameOriginXhrBridge.shouldBridgeHost("[::1]"))
        assertFalse(YueSameOriginXhrBridge.isIpLiteral("999.1.2.3"))
        assertFalse(YueSameOriginXhrBridge.isIpLiteral("1.2.3"))
        assertFalse(YueSameOriginXhrBridge.isIpLiteral("example.com"))
    }
}
