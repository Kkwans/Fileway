package io.github.kkwans.nasfilebrowser.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UGreenEndpointNormalizationTest {
    @Test fun stripsSchemesPathsAndExtractsInlinePort() {
        assertEquals("192.168.5.110" to 9443, normalizeUGreenEndpoint("192.168.5.110", 9443))
        assertEquals("192.168.5.110" to 9443, normalizeUGreenEndpoint("http://192.168.5.110", 9443))
        assertEquals("192.168.5.110" to 9443, normalizeUGreenEndpoint("https://192.168.5.110/", 9443))
        assertEquals("192.168.5.110" to 9444, normalizeUGreenEndpoint("https://192.168.5.110:9444/api", 9443))
        assertEquals("nas.local" to 9999, normalizeUGreenEndpoint("  nas.local:9999  ", 9443))
        assertEquals("::1" to 9443, normalizeUGreenEndpoint("https://[::1]:9443/", 8443))
    }
}
