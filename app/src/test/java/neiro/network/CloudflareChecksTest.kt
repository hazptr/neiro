package neiro.network

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CloudflareChecksTest {

    @Test
    fun `a site has its own host, www and subdomains`() {
        assertTrue(CloudflareChecks.isOfSite("example.com", "example.com"))
        assertTrue(CloudflareChecks.isOfSite("example.com", "www.example.com"))
        assertTrue(CloudflareChecks.isOfSite("www.example.com", "example.com"))
        assertTrue(CloudflareChecks.isOfSite("api.example.com", "www.example.com"))
    }

    @Test
    fun `another site that ends the same isn't it`() {
        assertFalse(CloudflareChecks.isOfSite("notexample.com", "example.com"))
        assertFalse(CloudflareChecks.isOfSite("example.com", "api.example.com"))
    }
}
