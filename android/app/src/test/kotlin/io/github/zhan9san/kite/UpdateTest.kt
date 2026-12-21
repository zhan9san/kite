package io.github.zhan9san.kite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateTest {
    @Test
    fun versionsCompareByNumber() {
        assertEquals(0, compareVersions("0.2.0", "0.2.0"))
        assertEquals(1, compareVersions("0.10.0", "0.9.9"))
        assertEquals(-1, compareVersions("0.1.1", "0.1.2"))
        assertEquals(1, compareVersions("1.0.0", "0.99.99"))
        assertNull(compareVersions("0.2", "0.2.0"))
        assertNull(compareVersions("0.2.0-dev", "0.2.0"))
    }

    @Test
    fun aNewerMacOffersTheUpdateAndAnOlderOneAsksForBrew() {
        assertEquals(UpdateState.Available("0.2.0"), updateFor(app = "0.1.1", mac = "0.2.0", dismissed = null))
        assertEquals(UpdateState.MacBehind("0.1.1"), updateFor(app = "0.2.0", mac = "0.1.1", dismissed = null))
        assertEquals(UpdateState.None, updateFor(app = "0.2.0", mac = "0.2.0", dismissed = null))
        assertEquals(UpdateState.None, updateFor(app = "0.2.0", mac = "unknown", dismissed = null))
    }

    @Test
    fun aDismissedVersionStaysHiddenUntilTheNextOne() {
        assertEquals(UpdateState.None, updateFor(app = "0.1.1", mac = "0.2.0", dismissed = "0.2.0"))
        assertEquals(UpdateState.Available("0.3.0"), updateFor(app = "0.1.1", mac = "0.3.0", dismissed = "0.2.0"))
    }

    @Test
    fun aManualCheckFollowsTheMac() {
        assertEquals(UpdateCheck.Install("0.2.1"), checkResult(app = "0.2.0", mac = "0.2.1", latest = "0.2.1"))
        assertEquals(UpdateCheck.Install("0.2.1"), checkResult(app = "0.2.0", mac = "0.2.1", latest = "0.3.0"))
        assertEquals(UpdateCheck.UpgradeMac("0.3.0"), checkResult(app = "0.2.0", mac = "0.2.0", latest = "0.3.0"))
        assertEquals(UpdateCheck.UpgradeMac("0.3.0"), checkResult(app = "0.2.0", mac = null, latest = "0.3.0"))
        assertEquals(UpdateCheck.UpToDate, checkResult(app = "0.2.0", mac = "0.2.0", latest = "0.2.0"))
        assertEquals(UpdateCheck.UpToDate, checkResult(app = "0.2.1", mac = "0.2.0", latest = "0.2.1"))
    }

    @Test
    fun githubsLatestReleaseRedirectGivesTheVersion() {
        assertEquals("0.2.0", releaseVersion("https://github.com/zhan9san/kite/releases/tag/v0.2.0"))
        assertThrows(java.io.IOException::class.java) { releaseVersion("https://github.com/zhan9san/kite/releases") }
        assertThrows(java.io.IOException::class.java) { releaseVersion("https://github.com/zhan9san/kite/releases/tag/nightly") }
    }

    @Test
    fun theApkComesFromTheVersionsRelease() {
        assertEquals("https://github.com/zhan9san/kite/releases/download/v0.2.0/kite.apk", apkUrl("0.2.0"))
    }
}
