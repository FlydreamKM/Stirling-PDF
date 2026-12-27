package dev.flydreamkm.stirlingpdf.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UrlSecurityPolicyTest {

    @Test
    fun httpsIsAllowedByDefaultForPublicAndLocalHosts() {
        val publicUrl = UrlSecurityPolicy.validate(" https://pdf.example.com/stirling/// ", allowCleartextLocalHttp = false)
        assertEquals("https://pdf.example.com/stirling", publicUrl.normalizedUrl)
        assertEquals("https", publicUrl.scheme)
        assertFalse(publicUrl.isPrivateLocalHost)

        val localHttps = UrlSecurityPolicy.validate("https://192.168.1.20:8443/", allowCleartextLocalHttp = false)
        assertEquals("https://192.168.1.20:8443", localHttps.normalizedUrl)
        assertTrue(localHttps.isPrivateLocalHost)
    }

    @Test
    fun cleartextHttpIsAlwaysForbiddenForPublicHostsEvenWhenOptedIn() {
        val publicHttpUrls = listOf(
            "http://example.com",
            "http://stirling.example.org:8080",
            "http://evil.local.example.com",
            "http://8.8.8.8:8080",
            "http://172.15.0.1:8080",
            "http://172.32.0.1:8080",
            "http://192.167.1.10:8080",
            "http://11.0.0.1:8080",
            "http://0.0.0.0:8080",
        )

        for (url in publicHttpUrls) {
            try {
                UrlSecurityPolicy.validate(url, allowCleartextLocalHttp = true)
                fail("Expected CLEARTEXT_HTTP_PUBLIC_FORBIDDEN for $url")
            } catch (ex: RemoteApiException) {
                assertEquals("Unexpected code for $url", RemoteErrorCode.CLEARTEXT_HTTP_PUBLIC_FORBIDDEN, ex.code)
            }
        }
    }

    @Test
    fun cleartextHttpForLocalAndPrivateLanRequiresExplicitOptIn() {
        val privateLocalUrls = listOf(
            "http://localhost:8080",
            "http://127.0.0.1:8080",
            "http://[::1]:8080",
            "http://stirling.local:8080",
            "http://nas.home.local/pdf/",
            "http://10.0.0.5:8080",
            "http://172.16.0.1:8080",
            "http://172.31.255.254:8080",
            "http://192.168.1.50:8080",
            "http://[fd12:3456:789a::1]:8080",
        )

        for (url in privateLocalUrls) {
            try {
                UrlSecurityPolicy.validate(url, allowCleartextLocalHttp = false)
                fail("Expected CLEARTEXT_HTTP_DISABLED when opt-in is false for $url")
            } catch (ex: RemoteApiException) {
                assertEquals("Unexpected code for $url", RemoteErrorCode.CLEARTEXT_HTTP_DISABLED, ex.code)
            }

            val allowed = UrlSecurityPolicy.validate(url, allowCleartextLocalHttp = true)
            assertEquals("http", allowed.scheme)
            assertTrue("Expected private/local host for $url", allowed.isPrivateLocalHost)
        }
    }

    @Test
    fun rejectsMalformedSchemesCredentialsAndQueryStrings() {
        val invalidUrls = listOf(
            "",
            "   ",
            "not-a-url",
            "ftp://files.example.com",
            "file:///etc/passwd",
            "https://user:pass@pdf.example.com",
            "https://pdf.example.com?token=abc",
            "https://pdf.example.com#section",
        )

        for (url in invalidUrls) {
            try {
                UrlSecurityPolicy.validate(url, allowCleartextLocalHttp = true)
                fail("Expected INVALID_SERVER_URL for '$url'")
            } catch (ex: RemoteApiException) {
                assertEquals("Unexpected code for '$url'", RemoteErrorCode.INVALID_SERVER_URL, ex.code)
            }
        }
    }
}
