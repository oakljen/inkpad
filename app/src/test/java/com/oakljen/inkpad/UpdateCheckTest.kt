package com.oakljen.inkpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test
    fun comparesVersions() {
        assertTrue(isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(isNewerVersion("1.10.0", "1.9.9"))
        assertTrue(isNewerVersion("v2", "1.9"))
        assertFalse(isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(isNewerVersion("1.0", "1.0.0"))
        assertFalse(isNewerVersion("v0.9", "1.0.0"))
        assertFalse(isNewerVersion("nightly", "1.0.0"))
        assertFalse(isNewerVersion("v2.0.0", ""))
    }

    @Test
    fun parsesReleaseJson() {
        val r = parseLatestRelease("""{"url":"x","html_url":"https:\/\/github.com\/oakljen\/inkpad\/releases\/tag\/v1.1.0","tag_name":"v1.1.0"}""")!!
        assertEquals("v1.1.0", r.tag)
        assertEquals("https://github.com/oakljen/inkpad/releases/tag/v1.1.0", r.url)
        assertNull(parseLatestRelease("""{"message":"Not Found"}"""))
        assertNull(parseLatestRelease("""{"tag_name":"v1","html_url":"http://evil"}"""))
    }
}
