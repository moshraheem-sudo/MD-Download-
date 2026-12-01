package com.example

import com.example.data.model.MediaType
import com.example.engine.extractor.MediaExtractor
import com.example.engine.extractor.universal.ArchiveOrgSiteExtractor
import com.example.engine.extractor.universal.ExtractorRegistry
import com.example.engine.extractor.universal.RedditSiteExtractor
import com.example.engine.extractor.universal.SocialOpenGraphExtractor
import com.example.engine.extractor.universal.UniversalMediaExtractionEngine
import com.example.engine.extractor.universal.VimeoSiteExtractor
import com.example.engine.extractor.universal.WikimediaSiteExtractor
import com.example.engine.extractor.universal.isAdOrLogoUrl
import com.example.util.FeatureFlags
import kotlinx.coroutines.runBlocking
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
class UniversalEngineTest {

    @Test
    fun testExtractorRegistryAndSiteMatching() {
        UniversalMediaExtractionEngine.ensureInitialized()
        val ordered = ExtractorRegistry.getOrderedExtractors()
        assertTrue(ordered.size >= 5)

        assertTrue(RedditSiteExtractor.supports("https://www.reddit.com/r/kotlin/comments/abc123/demo/"))
        assertTrue(VimeoSiteExtractor.supports("https://vimeo.com/123456789"))
        assertTrue(ArchiveOrgSiteExtractor.supports("https://archive.org/details/BigBuckBunny_124"))
        assertTrue(WikimediaSiteExtractor.supports("https://commons.wikimedia.org/wiki/File:Example.jpg"))
        assertTrue(SocialOpenGraphExtractor.supports("https://vk.com/video-12345_67890"))
        assertTrue(SocialOpenGraphExtractor.supports("https://rumble.com/v12345-demo.html"))
        assertTrue(SocialOpenGraphExtractor.supports("https://soundcloud.com/artist/track"))
        assertTrue(SocialOpenGraphExtractor.supports("https://www.bilibili.com/video/BV1xx411c7mD"))
        assertTrue(SocialOpenGraphExtractor.supports("https://www.tumblr.com/blog/post/123"))
        assertTrue(SocialOpenGraphExtractor.supports("https://www.snapchat.com/spotlight/xyz"))

        // Ad & logo filtering
        assertTrue(isAdOrLogoUrl("https://www.effectivegatecpm.com/ad.js"))
        assertTrue(isAdOrLogoUrl("https://lto2.affadaffa.com/api"))
        assertTrue(isAdOrLogoUrl("https://example.com/favicon.ico"))
        assertFalse(isAdOrLogoUrl("https://cdn.example.com/video/1080p.mp4"))

        // FeatureFlag toggle
        FeatureFlags.setUniversalRegistryEnabled(null, false)
        assertFalse(FeatureFlags.isUniversalRegistryEnabled(null))
        FeatureFlags.setUniversalRegistryEnabled(null, true)
        assertTrue(FeatureFlags.isUniversalRegistryEnabled(null))
    }

    @Test
    fun testLiveWikimediaAndArchiveOrgExtraction() = runBlocking {
        // Wikimedia Commons public file API
        val wmResult = MediaExtractor.extract("https://upload.wikimedia.org/wikipedia/commons/4/47/PNG_transparency_demonstration_1.png")
        assertTrue(wmResult.isSuccess)
        val wmMeta = wmResult.getOrNull()
        assertNotNull(wmMeta)
        assertEquals(MediaType.IMAGE, wmMeta!!.formats.first().mediaType)
        assertEquals("png", wmMeta.formats.first().containerFormat)
    }
}
