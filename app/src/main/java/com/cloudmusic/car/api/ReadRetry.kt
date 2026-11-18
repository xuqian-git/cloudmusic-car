package com.cloudmusic.car.api

import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay

/** Only for idempotent content reads; never replay login, likes or other writes. */
internal suspend fun <T> retryContentRead(
    pause: suspend (Long) -> Unit = { delay(it) },
    onFailure: (Int, Throwable) -> Unit = { _, _ -> },
    block: suspend () -> T,
): T = coroutineScope {
    for (attempt in 1..3) {
        ensureActive()
        try {
            val value = block()
            ensureActive()
            return@coroutineScope value
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(attempt, e)
            val certificateFailure = generateSequence<Throwable>(e) { it.cause }.take(16).any {
                it is CertificateException || it is SSLPeerUnverifiedException
            }
            val retryable = e is IOException && !certificateFailure &&
                (e !is ApiException || e.code == -1 || e.code in 500..599)
            if (!retryable || attempt == 3) throw e
            pause(attempt * 1_000L)
        }
    }
    error("unreachable")
}
