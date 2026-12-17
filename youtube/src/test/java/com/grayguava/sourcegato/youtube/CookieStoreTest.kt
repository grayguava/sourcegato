package com.grayguava.sourcegato.youtube

import com.grayguava.sourcegato.net.Http
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CookieStoreTest {

    private class MemoryStore(var stored: String? = null) : CookieStore {
        var saves = 0
        override fun load(): String? = stored
        override fun save(cookie: String?) {
            saves++
            stored = cookie
        }
    }

    @Test fun cookieLoadsFromStoreAndSavesOnChange() {
        val store = MemoryStore("SAPISID=seed")
        val innertube = Innertube(Http(OkHttpClient()), cookieStore = store)
        assertEquals("SAPISID=seed", innertube.cookie)

        innertube.cookie = "SAPISID=fresh"
        assertEquals("SAPISID=fresh", store.stored)
        assertEquals(1, store.saves)

        // Re-setting the same value does not re-save.
        innertube.cookie = "SAPISID=fresh"
        assertEquals(1, store.saves)

        innertube.cookie = null
        assertNull(store.stored)
        assertEquals(2, store.saves)
    }
}
