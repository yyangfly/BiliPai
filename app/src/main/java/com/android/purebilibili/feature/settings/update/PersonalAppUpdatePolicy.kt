package com.android.purebilibili.feature.settings

import com.android.purebilibili.BuildConfig

internal const val PERSONAL_UPDATE_APP_ID = "com.android.purebilibili.debug"
internal const val PERSONAL_UPDATE_REPOSITORY = "yyangfly/BiliPai"
internal const val PERSONAL_RELEASES_URL = "https://github.com/$PERSONAL_UPDATE_REPOSITORY/releases"
internal const val PERSONAL_RELEASES_API = "https://api.github.com/repos/$PERSONAL_UPDATE_REPOSITORY/releases"
internal const val PERSONAL_BUILD_METADATA = "build-metadata.json"

internal fun usesPersonalAppUpdates(): Boolean = BuildConfig.APPLICATION_ID == PERSONAL_UPDATE_APP_ID

internal fun personalUpdateVersionCode(tag: String): Int? {
    if (!tag.startsWith("personal-")) return null
    val code = tag.removePrefix("personal-").toIntOrNull()
    return code?.takeIf { it > 0 && tag == "personal-$it" }
}

internal fun personalReleaseAssetUrl(tag: String, name: String): String =
    "$PERSONAL_RELEASES_URL/download/$tag/$name"

internal fun validatedPersonalUpdateAsset(
    release: AppUpdateReleaseCandidate,
    metadata: AppReleaseBuildMetadata?,
): AppUpdateAsset? {
    if (metadata == null || metadata.appId != PERSONAL_UPDATE_APP_ID ||
        metadata.releaseTag != release.tagName ||
        metadata.versionCode != personalUpdateVersionCode(release.tagName) ||
        metadata.versionName.isBlank()
    ) return null
    val artifact = metadata.artifacts.singleOrNull() ?: return null
    if (!artifact.name.matches(Regex("BiliPai-[A-Za-z0-9._-]+\\.apk")) ||
        !isAppUpdateSha256(artifact.sha256) || artifact.sizeBytes <= 0L
    ) return null
    val apk = release.assets.singleOrNull { it.name == artifact.name } ?: return null
    if (apk.downloadUrl != personalReleaseAssetUrl(release.tagName, artifact.name) ||
        apk.sizeBytes != artifact.sizeBytes ||
        apk.sha256Digest?.equals(artifact.sha256, ignoreCase = true) == false
    ) return null
    return apk
}
