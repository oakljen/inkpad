package com.oakljen.inkpad

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniSyncTest {
    private fun tmp(name: String, bytes: ByteArray): File =
        File.createTempFile("omni", name).apply { writeBytes(bytes); deleteOnExit() }

    private fun body() = OmniMultipart(listOf(OmniPart("title", text = "x")), "BND")

    private class Fake(val replies: List<Any>) : OmniTransport {
        var calls = 0
        override fun put(url: String, token: String, body: OmniMultipart): OmniResponse {
            val r = replies[minOf(calls++, replies.size - 1)]
            if (r is IOException) throw r
            return r as OmniResponse
        }
    }

    @Test
    fun multipartHasContractPartsInOrderAndExactLength() {
        val ink = tmp(".inkpad", byteArrayOf(1, 2, 3, 4))
        val png0 = tmp(".png", byteArrayOf(9, 8)); val png1 = tmp(".png", byteArrayOf(7))
        val mp = OmniMultipart(omniParts("Caf\u00e9 notes", 1700000000123L, ink, listOf(png0, png1)), "BND")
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
        assertEquals(200, omniTitle("a".repeat(500)).length)
        assertEquals("Notebook", omniTitle("   "))
    }

    @Test
    fun retriesOnlyTransientFailures() {
        assertEquals(2000L, omniRetryDelayMs(503, null, 0))
        assertEquals(4000L, omniRetryDelayMs(429, null, 1))
        assertEquals(7000L, omniRetryDelayMs(429, 7, 0)) // Retry-After wins
        assertEquals(2000L, omniRetryDelayMs(NETWORK_ERROR, null, 0))
        assertNull(omniRetryDelayMs(429, 600, 0)) // asks for too long
        assertNull(omniRetryDelayMs(503, null, 3)) // out of attempts
        for (c in listOf(400, 401, 403, 409, 413, 415, 500)) assertNull(omniRetryDelayMs(c, null, 0))
    }

    @Test
    fun parsesResponses() {
        val ok = omniParseResponse(200, """{"notebookId":"n1","pageUrl":"/notebooks/n1","status":"updated","pagesChanged":[0, 2]}""")
        assertTrue(ok is OmniResult.Done)
        ok as OmniResult.Done
        assertEquals("updated", ok.status); assertEquals(listOf(0, 2), ok.pagesChanged); assertEquals("/notebooks/n1", ok.pageUrl)
        assertTrue(omniParseResponse(401, "") is OmniResult.TokenRejected)
        assertTrue(omniParseResponse(409, "{}") is OmniResult.Stale)
        val bad = omniParseResponse(413, """{"error":"too_large","message":"Too \"big\""}""") as OmniResult.Failed
        assertEquals("Too \"big\"", bad.message)
    }

    @Test
    fun uploadRetriesThenSucceeds() {
        val slept = mutableListOf<Long>()
        val t = Fake(listOf(IOException("down"), OmniResponse(503, 3, ""), OmniResponse(200, null, """{"status":"created","pagesChanged":[0]}""")))
        val r = omniUpload(t, "u", "tok", body(), { slept += it })
        assertTrue(r is OmniResult.Done)
        assertEquals(3, t.calls)
        assertEquals(listOf(2000L, 3000L), slept)
    }

    @Test
    fun uploadNeverRetriesOtherClientErrors() {
        val t = Fake(listOf(OmniResponse(401, null, "")))
        assertTrue(omniUpload(t, "u", "tok", body(), {}) is OmniResult.TokenRejected)
        assertEquals(1, t.calls)
        val t2 = Fake(listOf(OmniResponse(409, null, "")))
        assertTrue(omniUpload(t2, "u", "tok", body(), {}) is OmniResult.Stale)
        assertEquals(1, t2.calls)
    }

    @Test
    fun uploadGivesUpOfflineAfterAllAttempts() {
        val t = Fake(listOf(IOException("down")))
        assertTrue(omniUpload(t, "u", "tok", body(), {}) is OmniResult.Offline)
        assertEquals(4, t.calls)
    }

    @Test
    fun skipCheckAndValidation() {
        assertTrue(omniShouldSkip(5L, 5L, force = false))
        assertFalse(omniShouldSkip(5L, 5L, force = true))
        assertFalse(omniShouldSkip(4L, 5L, force = false))
        assertFalse(omniShouldSkip(-1L, 5L, force = false))
        assertEquals("https://omni.example.com", omniBaseUrl(" https://omni.example.com/ "))
        assertNull(omniBaseUrl("")); assertNull(omniBaseUrl("omni.example.com")); assertNull(omniBaseUrl("ftp://x"))
        assertEquals("https://h/api/notebooks/ab12", omniEndpoint("https://h", "ab12"))
        assertTrue(omniValidClientId("18f3a-bc")); assertFalse(omniValidClientId("a/b")); assertFalse(omniValidClientId(""))
    }
}
