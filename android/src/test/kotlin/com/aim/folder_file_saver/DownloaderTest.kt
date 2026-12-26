package com.aim.folder_file_saver

import com.aim.folder_file_saver.utils.SaverException
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Downloads from two local servers, which count as different hosts to each other. */
class DownloaderTest {

    /** Answers `/redirect` with a redirect to [redirectTo], anything else with "hello". */
    private class Server(private val redirectTo: () -> String = { "" }) {
        val requests = CopyOnWriteArrayList<String>()
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}"

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    runCatching {
                        socket.accept().use { client ->
                            val request = client.getInputStream().bufferedReader()
                                .lineSequence().takeWhile { it.isNotEmpty() }.joinToString("\n")
                            requests += request
                            val response = if (request.startsWith("GET /redirect")) {
                                "HTTP/1.1 302 Found\r\nLocation: ${redirectTo()}\r\nContent-Length: 0\r\n"
                            } else {
                                "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 5\r\n"
                            }
                            client.getOutputStream().write("${response}Connection: close\r\n\r\n".toByteArray())
                            if (!request.startsWith("GET /redirect")) {
                                client.getOutputStream().write("hello".toByteArray())
                            }
                        }
                    }
                }
            }
        }

        fun close() = socket.close()
    }

    private val outputDir: File = Files.createTempDirectory("ffs").toFile()
    private val headers = mapOf("X-Api-Key" to "secret", "Accept" to "text/x-test")
    private val servers = mutableListOf<Server>()

    private fun server(redirectTo: () -> String = { "" }) = Server(redirectTo).also { servers += it }

    @AfterTest
    fun cleanUp() {
        servers.forEach { it.close() }
        outputDir.deleteRecursively()
    }

    @Test
    fun redirectToAnotherHostDoesNotSendCredentials() {
        val other = server()
        val first = server { "${other.url}/final.txt" }

        val file = Downloader.download("${first.url}/redirect", outputDir, null, headers)

        assertEquals("final.txt", file.name)
        assertEquals("hello", file.readText())
        assertContains(first.requests.single(), "secret")
        assertFalse("secret" in other.requests.single())
        assertContains(other.requests.single(), "text/x-test")
    }

    @Test
    fun redirectOnTheSameHostKeepsHeaders() {
        val server = server { "/final.txt" }

        Downloader.download("${server.url}/redirect", outputDir, null, headers)

        assertEquals(2, server.requests.size)
        assertContains(server.requests.last(), "secret")
    }

    @Test
    fun endlessRedirectsFail() {
        val server = server { "/redirect" }

        val error = assertFailsWith<SaverException> {
            Downloader.download("${server.url}/redirect", outputDir, null, headers)
        }

        assertEquals("DOWNLOAD_FAILED", error.code)
    }
}
