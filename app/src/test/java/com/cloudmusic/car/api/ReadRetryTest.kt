package com.cloudmusic.car.api

import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReadRetryTest {
    @Test fun transientHandshakeRecoversWithoutReopeningPage() = runBlocking {
        var calls = 0
        val pauses = mutableListOf<Long>()
        val result = retryContentRead(pause = { pauses += it }) {
            calls++
            if (calls < 3) throw SSLHandshakeException("Connection reset by peer")
            listOf("liked playlist")
        }
        assertEquals(listOf("liked playlist"), result)
        assertEquals(listOf(1000L, 2000L), pauses)
        assertEquals(3, calls)
    }

    @Test fun persistentFailureStopsAndManualAttemptCanRecover() = runBlocking {
        var calls = 0
        val failure = IOException("offline")
        try {
            retryContentRead(pause = {}) { calls++; throw failure }
            fail("expected failure")
        } catch (e: IOException) { assertEquals(failure.javaClass, e.javaClass); assertEquals(failure.message, e.message) }
        assertEquals(3, calls)
        assertEquals("recovered", retryContentRead(pause = {}) { "recovered" })
    }

    @Test fun authAndCertificateFailuresAreNotRetried() = runBlocking {
        val failures = listOf(
            ApiException(104401, "expired"),
            SSLHandshakeException("untrusted").apply { initCause(CertificateException("untrusted")) },
        )
        failures.forEach { failure ->
            var calls = 0
            try {
                retryContentRead(pause = { fail("must not retry") }) { calls++; throw failure }
                fail("expected failure")
            } catch (e: IOException) { assertEquals(failure.javaClass, e.javaClass); assertEquals(failure.message, e.message) }
            assertEquals(1, calls)
        }
    }

    @Test fun leavingPageDoesNotRetryCancelledLoad() = runBlocking {
        val cancellation = CancellationException("page disposed")
        try {
            retryContentRead(pause = { fail("must not retry") }, onFailure = { _, _ -> fail("not a load error") }) {
                throw cancellation
            }
            fail("expected cancellation")
        } catch (e: CancellationException) { assertEquals(cancellation.message, e.message) }
    }
}
