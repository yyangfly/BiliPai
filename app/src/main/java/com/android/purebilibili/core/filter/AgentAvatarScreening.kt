package com.android.purebilibili.core.filter

import android.graphics.Bitmap
import android.os.SystemClock
import coil3.BitmapImage
import coil3.Image
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import com.android.purebilibili.core.coroutines.AppScope
import com.android.purebilibili.core.network.NetworkModule
import com.android.purebilibili.core.store.ContentFilterRules
import com.android.purebilibili.core.store.ContentFilterSnapshot
import com.android.purebilibili.core.util.FormatUtils
import com.android.purebilibili.core.util.backgroundImagePreload
import com.android.purebilibili.data.model.response.ReplyItem
import com.android.purebilibili.data.repository.AgentAvatarMatcher
import com.android.purebilibili.data.repository.authorMid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import kotlin.math.roundToInt

/** Shares Coil's thumb cache with the comment UI. Keeps only verdicts in memory, keyed by image URL. */
internal object AgentAvatarScreening {
    private const val PREFLIGHT_BUDGET_MS = 120L
    private const val PREFLIGHT_LIMIT = 16
    private val loadPermits = Semaphore(4)
    private val analysisDispatcher = Dispatchers.Default.limitedParallelism(2)
    private val scans = AgentAvatarScanQueue<Bitmap>(AppScope.ioScope, SystemClock::elapsedRealtime) { bitmap ->
        withContext(analysisDispatcher) {
            try {
                analyze(bitmap)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
    val matchRevision = scans.matchRevision

    fun isEnabled(rules: ContentFilterSnapshot) = rules.hideAiReplies && rules.aiReplyPolicy.whaleMaidAvatarEnabled

    suspend fun matchedAuthors(
        replies: Sequence<ReplyItem>,
        rules: ContentFilterSnapshot,
        currentMid: Long,
        preflight: Boolean = true,
    ): Set<Long> {
        if (!isEnabled(rules)) return emptySet()
        val excluded = rules.aiReplyAllowedMids + rules.aiReplyConfirmedMids + rules.aiReplyRememberedMids + currentMid
        val avatars = linkedMapOf<String, MutableSet<Long>>()
        val normalizedUrls = mutableMapOf<String, String?>()
        val children = ArrayDeque<ReplyItem>()
        fun collect(reply: ReplyItem) {
            val uid = reply.authorMid()
            val raw = reply.member.avatar
            if (!reply.invisible && uid > 0L && uid !in excluded && raw.isNotBlank()) {
                val url = normalizedUrls.getOrPut(raw) { normalizedAvatarUrl(raw) }
                if (url != null) avatars.getOrPut(url, ::mutableSetOf).add(uid)
            }
            reply.replies?.let(children::addAll)
        }
        replies.forEach(::collect)
        while (children.isNotEmpty()) collect(children.removeFirst())

        val context = NetworkModule.appContext
        if (preflight && avatars.isNotEmpty() && context != null) {
            val jobs = avatars.keys.asSequence().filter(::canPreflight)
                .mapNotNull { url ->
                    scans.enqueue(url) {
                        loadPermits.withPermit {
                            if (ContentFilterRules.current.value?.let(::isEnabled) == false) return@withPermit null
                            val request = ImageRequest.Builder(context)
                                .data(url)
                                .size(AgentAvatarMatcher.MAX_EDGE)
                                .allowHardware(false)
                                .networkCachePolicy(CachePolicy.DISABLED)
                                .backgroundImagePreload()
                                .build()
                            val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
                            (result?.image as? BitmapImage)?.bitmap
                        }
                    }
                }.take(PREFLIGHT_LIMIT).toList()
            jobs.forEach(Job::start)
            withTimeoutOrNull(PREFLIGHT_BUDGET_MS) { jobs.joinAll() }
        }
        return buildSet {
            for (url in scans.matchingUrls(avatars.keys)) addAll(avatars.getValue(url))
        }
    }

    /** Covers avatars beyond the preflight budget using the image already decoded for display. */
    fun observeDisplayed(url: String, image: Image) {
        val rules = ContentFilterRules.current.value ?: return
        if (!isEnabled(rules) || image !is BitmapImage) return
        val key = normalizedAvatarUrl(url) ?: return
        scans.enqueue(key, displayed = image.bitmap)?.start()
    }

    private fun analyze(original: Bitmap): Boolean? {
        if (original.isRecycled || original.config == Bitmap.Config.HARDWARE) return null
        val maxEdge = AgentAvatarMatcher.MAX_EDGE
        val longestSide = maxOf(original.width, original.height)
        val bitmap = if (longestSide <= maxEdge) original else {
            val scale = maxEdge.toFloat() / longestSide
            val width = (original.width * scale).roundToInt().coerceAtLeast(1)
            val height = (original.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(original, width, height, true)
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return AgentAvatarMatcher.matches(pixels, bitmap.width, bitmap.height)
    }

    private fun normalizedAvatarUrl(raw: String): String? {
        val url = FormatUtils.fixImageUrl(raw)
        return url.takeIf { it.startsWith("https://") && it.length <= 1024 }
    }

    private fun canPreflight(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.path ?: return false
        val extension = path.substringAfterLast('.').lowercase()
        return (host.endsWith(".hdslb.com") || host.endsWith(".biliimg.com")) &&
            uri.userInfo == null && uri.port == -1 && uri.query == null && uri.fragment == null &&
            path.startsWith("/bfs/face/") && !path.endsWith("/noface.jpg") &&
            (extension == "jpg" || extension == "jpeg" || extension == "png" || extension == "webp")
    }
}

internal fun ImageRequest.Builder.observeAgentAvatar(url: String) = apply {
    allowHardware(false)
    listener(onSuccess = { _, result -> AgentAvatarScreening.observeDisplayed(url, result.image) })
}
