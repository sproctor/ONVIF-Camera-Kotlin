package com.seanproctor.onvifcamera.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The socket lifecycle every platform shares: on Android, closing the socket is what releases
 * the multicast lock, so a socket left open is a lock left held.
 */
class ProbingSocketListenerTest {

    /** Each counter has one writer: sendProbe runs on the probe coroutine, close once at the end. */
    private class FakeProbeSocket(
        private val replies: List<Datagram> = emptyList(),
        private val sendFailure: IOException? = null,
    ) : ProbeSocket {
        val messages = mutableListOf<String>()
        @Volatile var sends = 0
        @Volatile var closes = 0
        private var received = 0

        override fun sendProbe(message: ByteArray) {
            sendFailure?.let { throw it }
            messages += message.decodeToString()
            sends++
        }

        override fun receive(): Datagram? = replies.getOrNull(received)?.also { received++ }

        override fun close() {
            closes++
        }
    }

    @Test
    fun probeIsSentThreeTimesUnchangedAndTheSocketClosesOnCancel() = runTest {
        val socket = FakeProbeSocket()
        val collector = launch(Dispatchers.Default) {
            ProbingSocketListener { socket }.listenForPackets().collect { }
        }
        // Real time: the retransmission gaps are real delays on Dispatchers.IO.
        withContext(Dispatchers.Default) {
            withTimeout(5.seconds) {
                while (socket.sends < 3) delay(10)
            }
            // The schedule stops at three; give a fourth send time to show up if it would.
            delay(600)
        }
        collector.cancelAndJoin()

        assertEquals(3, socket.sends)
        assertEquals(1, socket.messages.distinct().size, "every retransmission is the same message")
        assertTrue("Probe" in socket.messages.first(), socket.messages.first())
        assertEquals(1, socket.closes)
    }

    @Test
    fun aReceivedDatagramIsEmittedAndStoppingCollectionClosesTheSocket() = runTest {
        val reply = Datagram("reply".encodeToByteArray(), "192.168.1.10")
        val socket = FakeProbeSocket(replies = listOf(reply))

        val first = withContext(Dispatchers.Default) {
            ProbingSocketListener { socket }.listenForPackets().first()
        }

        assertEquals(reply, first)
        assertEquals(1, socket.closes)
    }

    @Test
    fun aSendFailureFailsTheFlowAndClosesTheSocket() = runTest {
        val socket = FakeProbeSocket(sendFailure = IOException("no route"))

        val error = assertFailsWith<IOException> {
            withContext(Dispatchers.Default) {
                ProbingSocketListener { socket }.listenForPackets().collect { }
            }
        }

        assertEquals("no route", error.message)
        assertEquals(1, socket.closes)
    }
}
