package com.oakljen.inkpad

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemSyncTest {
    private fun tmp(name: String, bytes: ByteArray): File =
        File.createTempFile("omni", name).apply { writeBytes(bytes); deleteOnExit() }

    private fun body() = SystemMultipart(listOf(SystemPart("title", text = "x")), "BND")

    private class Fake(val replies: List<Any>) : SystemTransport {
        var calls = 0
        override fun put(url: String, token: String, body: SystemMultipart): SystemResponse {
            val r = replies[minOf(calls++, replies.size - 1)]
            if (r is IOException) throw r
            return r as SystemResponse
        }
    }

    @Test
    fun multipartHasContractPartsInOrderAndExactLength() {
        val ink = tmp(".inkpad", byteArrayOf(1, 2, 3, 4))
        val png0 = tmp(".png", byteArrayOf(9, 8)); val png1 = tmp(".png", byteArrayOf(7))
        val mp = SystemMultipart(systemParts("Caf\u00e9 notes", 1700000000123L, ink, listOf(png0, png1)), "BND")
        val out = ByteArrayOutputStream().also { mp.writeTo(it) }.toByteArray()
        assertEquals(out.size.toLong(), mp.contentLength())
        val text = out.toString(Charsets.ISO_8859_1)
        val names = Regex("form-data; name=\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }.toList()
        assertEquals(listOf("title", "modifiedAt", "pageCount", "file", "page-0", "page-1"), names)
        assertTrue(text.contains("name=\"pageCount\"\r\n\r\n2\r\n"))
        assertTrue(text.contains("name=\"modifiedAt\"\r\n\r\n1700000000123\r\n"))
        assertTrue(text.contains("Content-Type: application/octet-stream"))
        assertTrue(text.contains("Content-Type: image/png"))
        assertTrue(text.endsWith("--BND--\r\n"))
        assertEquals("multipart/form-data; boundary=BND", mp.contentType)
    }

    @Test
    fun titleIsClampedAndNeverEmpty() {
        assertEquals(200, systemTitle("a".repeat(500)).length)
        assertEquals("Notebook", systemTitle("   "))
    }

    @Test
    fun retriesOnlyTransientFailures() {
        assertEquals(2000L, systemRetryDelayMs(503, null, 0))
        assertEquals(4000L, systemRetryDelayMs(429, null, 1))
        assertEquals(7000L, systemRetryDelayMs(429, 7, 0)) // Retry-After wins
        assertEquals(2000L, systemRetryDelayMs(NETWORK_ERROR, null, 0))
        assertNull(systemRetryDelayMs(429, 600, 0)) // asks for too long
        assertNull(systemRetryDelayMs(503, null, 3)) // out of attempts
        for (c in listOf(400, 401, 403, 409, 413, 415, 500)) assertNull(systemRetryDelayMs(c, null, 0))
    }

    @Test
    fun parsesResponses() {
        val ok = systemParseResponse(200, """{"notebookId":"n1","pageUrl":"/notebooks/n1","status":"updated","pagesChanged":[0, 2]}""")
        assertTrue(ok is SystemResult.Done)
        ok as SystemResult.Done
        assertEquals("updated", ok.status); assertEquals(listOf(0, 2), ok.pagesChanged); assertEquals("/notebooks/n1", ok.pageUrl)
        assertTrue(systemParseResponse(401, "") is SystemResult.TokenRejected)
        assertTrue(systemParseResponse(409, "{}") is SystemResult.Stale)
        val bad = systemParseResponse(413, """{"error":"too_large","message":"Too \"big\""}""") as SystemResult.Failed
        assertEquals("Too \"big\"", bad.message)
    }

    @Test
    fun uploadRetriesThenSucceeds() {
        val slept = mutableListOf<Long>()
        val t = Fake(listOf(IOException("down"), SystemResponse(503, 3, ""), SystemResponse(200, null, """{"status":"created","pagesChanged":[0]}""")))
        val r = systemUpload(t, "u", "tok", body(), { slept += it })
        assertTrue(r is SystemResult.Done)
        assertEquals(3, t.calls)
        assertEquals(listOf(2000L, 3000L), slept)
    }

    @Test
    fun uploadNeverRetriesOtherClientErrors() {
        val t = Fake(listOf(SystemResponse(401, null, "")))
        assertTrue(systemUpload(t, "u", "tok", body(), {}) is SystemResult.TokenRejected)
        assertEquals(1, t.calls)
        val t2 = Fake(listOf(SystemResponse(409, null, "")))
        assertTrue(systemUpload(t2, "u", "tok", body(), {}) is SystemResult.Stale)
        assertEquals(1, t2.calls)
    }

    @Test
    fun uploadGivesUpOfflineAfterAllAttempts() {
        val t = Fake(listOf(IOException("down")))
        assertTrue(systemUpload(t, "u", "tok", body(), {}) is SystemResult.Offline)
        assertEquals(4, t.calls)
    }

    @Test
    fun skipCheckAndValidation() {
        assertTrue(systemShouldSkip(5L, 5L, force = false))
        assertFalse(systemShouldSkip(5L, 5L, force = true))
        assertFalse(systemShouldSkip(4L, 5L, force = false))
        assertFalse(systemShouldSkip(-1L, 5L, force = false))
        assertEquals("https://omni.example.com", systemBaseUrl(" https://omni.example.com/ "))
        assertNull(systemBaseUrl("")); assertNull(systemBaseUrl("omni.example.com")); assertNull(systemBaseUrl("ftp://x"))
        assertEquals("https://h/api/notebooks/ab12", systemEndpoint("https://h", "ab12"))
        assertTrue(systemValidClientId("18f3a-bc")); assertFalse(systemValidClientId("a/b")); assertFalse(systemValidClientId(""))
    }

    @Test
    fun systemSyncOnlyWhenEverythingIsOn() {
        assertTrue(systemShouldSync(configured = true, enabled = true, notebookOn = true))
        assertFalse(systemShouldSync(true, true, false))
        assertFalse(systemShouldSync(true, false, true))
        assertFalse(systemShouldSync(false, true, true))
        assertFalse(systemNewNotebookStart(false))
        assertTrue(systemNewNotebookStart(true))
    }
}
