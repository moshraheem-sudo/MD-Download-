package com.example

import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.playlist.PlaylistExtractionEngine
import com.example.engine.torrent.TorrentParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistAndTorrentTest {

    @Test
    fun testPlaylistDetectionAndYtInitialDataParsing() {
        assertTrue(PlaylistExtractionEngine.isPlaylistUrl("https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"))
        assertTrue(PlaylistExtractionEngine.isPlaylistUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"))
        assertFalse(PlaylistExtractionEngine.isPlaylistUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))

        val fakeHtml = """
            <html><body><script>
            var ytInitialData = {
                "header": {
                    "playlistHeaderRenderer": {
                        "title": { "simpleText": "Kotlin Tutorials" },
                        "ownerText": { "runs": [ { "text": "IRQ Dev" } ] }
                    }
                },
                "contents": {
                    "items": [
                        { "playlistVideoRenderer": { "videoId": "jNQXAC9IVRw", "title": { "runs": [ { "text": "Me at the zoo" } ] }, "lengthText": { "simpleText": "0:19" } } },
                        { "playlistVideoRenderer": { "videoId": "dQw4w9WgXcQ", "title": { "runs": [ { "text": "Demo Clip" } ] }, "lengthText": { "simpleText": "3:32" } } }
                    ]
                }
            };
            </script></body></html>
        """.trimIndent()

        val parsed = PlaylistExtractionEngine.parseYouTubePlaylistHtml("https://www.youtube.com/playlist?list=PL1234567890", fakeHtml)
        assertEquals("Kotlin Tutorials", parsed.title)
        assertEquals("IRQ Dev", parsed.author)
        assertEquals(2, parsed.items.size)
        assertEquals("jNQXAC9IVRw", parsed.items[0].id)
        assertEquals("0:19", parsed.items[0].durationText)
    }

    @Test
    fun testMagnetAndBencodeTorrentParsing() {
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Big+Buck+Bunny&xl=10485760&tr=https%3A%2F%2Ftracker.example.com%2Fannounce&ws=https%3A%2F%2Fcdn.example.com%2Fbbb.mp4"
        assertTrue(TorrentParser.isTorrentOrMagnet(magnet))
        assertEquals(magnet, MediaExtractor.sanitizeAndExtractUrl("Download this: $magnet"))

        val meta = TorrentParser.parseMagnetUri(magnet)
        assertNotNull(meta)
        assertEquals("0123456789abcdef0123456789abcdef01234567", meta!!.infoHashHex)
        assertEquals("Big Buck Bunny", meta.name)
        assertEquals(10485760L, meta.totalBytes)
        assertEquals(1, meta.trackers.size)
        assertEquals(1, meta.webSeeds.size)
        assertEquals("https://cdn.example.com/bbb.mp4", meta.webSeeds[0])

        // Bencode single-file .torrent test
        val bencode = "d8:announce28:http://tracker.test/announce4:infod6:lengthi4096e4:name8:test.mp412:piece lengthi16384e6:pieces20:12345678901234567890ee".toByteArray(Charsets.ISO_8859_1)
        val parsedTorrent = TorrentParser.parseTorrentBytes("https://example.com/test.torrent", bencode)
        assertNotNull(parsedTorrent)
        assertEquals("test.mp4", parsedTorrent!!.name)
        assertEquals(4096L, parsedTorrent.totalBytes)
        assertEquals(40, parsedTorrent.infoHashHex.length)
    }
}
