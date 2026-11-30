package com.example.myapplication.data

import org.junit.Assert.*
import org.junit.Test

class SyncEndpointTest {
    @Test fun laptop_address_uses_backend_port_and_keeps_explicit_port() {
        assertEquals("http://192.168.1.20:8002", normalizeSyncEndpoint(" 192.168.1.20 "))
        assertEquals("https://medos.local:8443", normalizeSyncEndpoint("https://medos.local:8443/"))
        assertEquals("http://[::1]:8002", normalizeSyncEndpoint("http://[::1]"))
    }
    @Test fun invalid_or_non_endpoint_input_is_rejected() {
        listOf("", "file:///etc/hosts", "http://user:secret@host", "http://host/path", "http://host?token=x", "http://host:70000", "bad host").forEach {
            assertNull(it, normalizeSyncEndpoint(it))
        }
    }
}
