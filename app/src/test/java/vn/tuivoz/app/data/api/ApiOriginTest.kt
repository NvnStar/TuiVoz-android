package vn.tuivoz.app.data.api

import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class ApiOriginTest {
    @Test fun canonicalizesOriginAndKeepsNonDefaultPorts() {
        val origin = checkNotNull(ApiOrigin.parse("  HTTPS://Private.Example:443/ "))
        assertEquals("https://private.example", origin.value)
        assertEquals(origin.namespace, ApiOrigin.parse("https://private.example")?.namespace)
        assertEquals(64, origin.namespace.length)
        assertEquals("https://private.example:65535", ApiOrigin.parse("https://private.example:65535")?.value)
        assertEquals("http://10.0.2.2:3000", ApiOrigin.fromBuild("http://10.0.2.2:3000").value)
    }

    @Test fun rejectsMalformedOrNonOriginInput() {
        for (value in listOf(
            "", "private.example", "http://private.example", "https:///private.example",
            "https://user@private.example", "https://private.example\\", "https://private.example.",
            "https://pri vate.example", "https://private.example\n/", "https://*.example",
            "https://private.example:", "https://private.example:0", "https://private.example:65536",
            "https://private.example:+443", "https://%65xample.org", "https://private.example//",
            "https://private.example/api", "https://private.example?", "https://private.example#"
        )) assertNull(value, ApiOrigin.parse(value))
    }

    @Test fun matchesSchemeHostAndEffectivePort() {
        val origin = checkNotNull(ApiOrigin.parse("https://private.example:8443"))
        assertTrue(origin.matches(URI("https://PRIVATE.example:8443/t/1")))
        assertFalse(origin.matches(URI("https://private.example/t/1")))
        assertFalse(origin.matches(URI("http://private.example:8443/t/1")))
        assertFalse(origin.matches(URI("https://other.example:8443/t/1")))
    }
}
