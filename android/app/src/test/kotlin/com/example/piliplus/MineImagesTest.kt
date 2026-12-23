package com.example.piliplus

import org.junit.Assert.assertEquals
import org.junit.Test

class MineImagesTest {
    @Test fun thumbnailUrlUpgradesHttpAndAppendsQualitySuffix() {
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/a.jpg@10q.webp",
            mineThumbnailUrl("http://i0.hdslb.com/bfs/archive/a.jpg", 10),
        )
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/a.jpg",
            mineThumbnailUrl("http://i0.hdslb.com/bfs/archive/a.jpg", 100),
        )
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/a.jpg@360w_200h_60q.avif",
            mineThumbnailUrl("https://i0.hdslb.com/bfs/archive/a.jpg@360w_200h.avif", 60),
        )
    }
}
