package app.absentmotion.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class OpenMotionResolverTest {
    @Test fun allowlistsOnlyOpenMotionResolverPackageEndpoints() {
        assertTrue(openMotionResolverUrl(URI("https://resolver.openmotionapp.my.id/api/am/official/package?url=https%3A%2F%2Falight.link%2Fabc")))
        assertTrue(openMotionResolverUrl(URI("https://resolver.openmotionapp.my.id/api/am/public/package?url=https%3A%2F%2Falight.link%2Fabc")))
        assertFalse(openMotionResolverUrl(URI("http://resolver.openmotionapp.my.id/api/am/official/package?url=abc")))
        assertFalse(openMotionResolverUrl(URI("https://resolver.openmotionapp.my.id/api/am/status")))
        assertFalse(openMotionResolverUrl(URI("https://resolver.openmotionapp.my.id.evil.example/api/am/official/package?url=abc")))
        assertFalse(openMotionResolverUrl(URI("https://resolver.openmotionapp.my.id:8443/api/am/official/package?url=abc")))
    }

    @Test fun buildsHttpsEncodedResolverPackageUrls() {
        val httpShare = URI("http://alight.link/SharedProject")
        val official = openMotionPackageUrl(httpShare, official = true)
        val publicUrl = openMotionPackageUrl(httpShare, official = false)
        assertEquals("https://resolver.openmotionapp.my.id/api/am/official/package?url=https%3A%2F%2Falight.link%2FSharedProject", official.toString())
        assertEquals("https://resolver.openmotionapp.my.id/api/am/public/package?url=https%3A%2F%2Falight.link%2FSharedProject", publicUrl.toString())
    }

    @Test fun projectFileHopAllowsResolverOnlyForAlightShares() {
        val share = URI("https://alight.link/SharedProject")
        val official = openMotionPackageUrl(share, official = true)
        val publicUrl = openMotionPackageUrl(share, official = false)
        assertTrue(projectFileHop(share, official))
        assertTrue(projectFileHop(share, publicUrl))
        assertFalse(projectFileHop(share, URI("https://untrusted.example/project.zip")))
    }
}
