package ru.yourok.torrserve.server.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineApiTest {
    @Test
    fun recognizesForkVersionsWithMinorReleases() {
        assertEquals(5, OfflineApi.major("Storreserver.5"))
        assertEquals(6, OfflineApi.major("Storreserver.6.1"))
        assertEquals(6, OfflineApi.major("StorreServer v.6.10"))
        assertNull(OfflineApi.major("MatriX.145"))
        assertNull(OfflineApi.major("Silo.1"))
    }
}
