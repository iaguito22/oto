package io.github.iaguito22.oto

import org.junit.Assert.*
import org.junit.Test

class MemCacheTest {
    @Test fun releasesLeastRecentlyUsedEntries() {
        val cache = MemCache<String, String>(3)
        cache.put("a", "A"); cache.put("b", "B"); cache.put("c", "C")
        assertEquals("A", cache.get("a"))
        cache.put("d", "D")
        assertNull(cache.get("b"))
        assertEquals("A", cache.get("a")); assertEquals("C", cache.get("c")); assertEquals("D", cache.get("d"))
    }
}
