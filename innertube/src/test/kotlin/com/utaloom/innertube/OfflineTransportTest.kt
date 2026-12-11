package com.utaloom.innertube

import com.utaloom.innertube.models.YouTubeClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OfflineTransportTest {
    @Test fun existingTransportBlocksOfflineRequestsAndResumesOnline() = runBlocking {
        val engine = MockEngine { respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json")) }
        HttpClient(engine) { install(ContentNegotiation) { json() } }.use { client ->
            val api = InnerTube(client)
            api.search(YouTubeClient.WEB_REMIX, query = "online")
            assertEquals(1, engine.requestHistory.size)
            api.offlineMode = true
            assertTrue(runCatching { api.search(YouTubeClient.WEB_REMIX, query = "offline") }.isFailure)
            assertTrue(runCatching { api.extractionTransport().httpClient.get("https://example.org/audio") }.isFailure)
            assertEquals(1, engine.requestHistory.size)
            api.offlineMode = false
            api.search(YouTubeClient.WEB_REMIX, query = "online again")
            assertEquals(2, engine.requestHistory.size)
        }
    }
}
