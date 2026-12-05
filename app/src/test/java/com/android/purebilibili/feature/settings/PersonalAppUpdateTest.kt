package com.android.purebilibili.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonalAppUpdateTest {
    @Test
    fun selectsTheHighestPersonalVersionCodeFromPublishedReleases() {
        val releases = """
            [
              {"tag_name":"v0.12.0"},
              {"tag_name":"personal-642","published_at":"2026-12-05T08:00:00Z"},
              {"tag_name":"personal-643","published_at":"2026-12-04T08:00:00Z"},
              {"tag_name":"personal-644","draft":true},
              {"tag_name":"personal-645","prerelease":true}
            ]
        """.trimIndent()
        assertEquals("personal-643", AppUpdateChecker.selectLatestPersonalRelease(releases)?.tagName)
        assertNull(AppUpdateChecker.selectLatestPersonalRelease("""[{"tag_name":"v0.12.0"}]"""))
    }

    @Test
    fun acceptsOnlyAnApkWithMatchingPersonalReleaseMetadata() {
        val name = "BiliPai-0.11.8-optimized.apk"
        val tag = "personal-642"
        val digest = "1".repeat(64)
        val apk = AppUpdateAsset(
            name, personalReleaseAssetUrl(tag, name), 100L, "application/vnd.android.package-archive",
            "sha256:$digest",
        )
        val release = AppUpdateReleaseCandidate(tag, PERSONAL_RELEASES_URL, "", null, listOf(apk), false)
        val info = AppReleaseBuildMetadata(
            appId = PERSONAL_UPDATE_APP_ID,
            versionName = "0.11.8-optimized",
            versionCode = 642,
            releaseTag = tag,
            artifacts = listOf(AppReleaseBuildArtifact(name, digest, 100L)),
        )
        assertEquals(apk, validatedPersonalUpdateAsset(release, info))
        assertNull(validatedPersonalUpdateAsset(release, info.copy(appId = "com.android.purebilibili")))
        assertNull(validatedPersonalUpdateAsset(release, info.copy(versionCode = 641)))
        assertNull(validatedPersonalUpdateAsset(release, info.copy(artifacts = listOf(AppReleaseBuildArtifact(name, "", 100L)))))
        val foreign = apk.copy(downloadUrl = "https://github.com/jay3-yy/BiliPai/releases/download/$tag/$name")
        assertNull(validatedPersonalUpdateAsset(release.copy(assets = listOf(foreign)), info))
        val altered = apk.copy(digest = "sha256:${"2".repeat(64)}")
        assertNull(validatedPersonalUpdateAsset(release.copy(assets = listOf(altered)), info))
    }
}
