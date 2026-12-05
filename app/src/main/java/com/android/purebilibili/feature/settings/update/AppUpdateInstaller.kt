package com.android.purebilibili.feature.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Suppress("DEPRECATION")
internal suspend fun isCompatiblePersonalUpdate(
    context: Context,
    apkFile: File,
    expectedVersionCode: Int,
): Boolean = withContext(Dispatchers.IO) {
    val flags = if (Build.VERSION.SDK_INT >= 28) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else PackageManager.GET_SIGNATURES
    runCatching {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return@runCatching false
        val installed = pm.getPackageInfo(context.packageName, flags)
        val archiveSigners = appUpdateSigners(archive)
        archive.packageName == PERSONAL_UPDATE_APP_ID &&
            archive.packageName == installed.packageName &&
            appUpdateVersionCode(archive) == expectedVersionCode.toLong() &&
            appUpdateVersionCode(archive) > appUpdateVersionCode(installed) &&
            archiveSigners.isNotEmpty() && archiveSigners == appUpdateSigners(installed)
    }.getOrDefault(false)
}

@Suppress("DEPRECATION")
private fun appUpdateSigners(info: PackageInfo): Set<Signature> {
    val signers = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
    return signers?.toSet().orEmpty()
}

@Suppress("DEPRECATION")
private fun appUpdateVersionCode(info: PackageInfo): Long =
    if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

internal fun installDownloadedAppUpdate(
    context: Context,
    apkFile: File
): AppUpdateInstallAction {
    require(apkFile.exists()) { "APK 文件不存在: ${apkFile.absolutePath}" }

    val canRequestPackageInstalls = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.packageManager.canRequestPackageInstalls()
    } else {
        true
    }
    val installAction = resolveAppUpdateInstallAction(
        sdkInt = Build.VERSION.SDK_INT,
        canRequestPackageInstalls = canRequestPackageInstalls
    )

    if (installAction == AppUpdateInstallAction.OPEN_UNKNOWN_SOURCES_SETTINGS) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return installAction
    }

    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        apkFile
    )
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(intent)
    return installAction
}
