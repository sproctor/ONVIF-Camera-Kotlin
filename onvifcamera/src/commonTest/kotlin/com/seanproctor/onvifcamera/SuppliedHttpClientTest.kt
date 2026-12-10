package com.seanproctor.onvifcamera

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The companion calls that take an `httpClient` send through it, and leave it open: the library
 * works with a configuration of the caller's client and closes only that.
 */
class SuppliedHttpClientTest {
    private val soap = headersOf(HttpHeaders.ContentType, "application/soap+xml; charset=utf-8")

    private fun clientAnswering(status: HttpStatusCode, body: String = ""): Pair<HttpClient, MockEngine> {
        val engine = MockEngine { respond(body, status, soap) }
        return HttpClient(engine) to engine
    }

    /** The caller's client still sends after the library is done with it. */
    private suspend fun assertStillOpen(client: HttpClient) {
        client.get("http://camera.test/still-open")
    }

    @Test
    fun isReachableEndpointSendsThroughTheSuppliedClient() = runTest {
        val (client, engine) = clientAnswering(HttpStatusCode.OK)
        client.use {
            assertTrue(OnvifDevice.isReachableEndpoint(URL, httpClient = client))
            assertEquals(URL, engine.requestHistory.single().url.toString())
            assertStillOpen(client)
        }
    }

    @Test
    fun isReachableEndpointReportsANon2xxAsUnreachable() = runTest {
        val (client, _) = clientAnswering(HttpStatusCode.NotFound)
        client.use {
            assertFalse(OnvifDevice.isReachableEndpoint(URL, httpClient = client))
        }
    }

    @Test
    fun getHostnameSendsThroughTheSuppliedClient() = runTest {
        val (client, engine) = clientAnswering(HttpStatusCode.OK, readResourceFile("hostname.xml"))
        client.use {
            assertEquals("CAMERA-01", OnvifDevice.getHostname(URL, httpClient = client))
            assertEquals(URL, engine.requestHistory.single().url.toString())
            assertStillOpen(client)
        }
    }

    private companion object {
        const val URL = "http://camera.test/onvif/device_service"
    }
}
