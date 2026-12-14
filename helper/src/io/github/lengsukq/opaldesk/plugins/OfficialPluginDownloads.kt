package io.github.lengsukq.opaldesk.plugins

import android.content.Context
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.DownloadRoute
import java.io.File
import java.io.IOException
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Fixed repository channel; downloaded bytes have no authority until daemon verification. */
internal object OfficialPluginDownloads {
    const val MOONLIGHT_URL =
        "https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/moonlight/opaldesk-moonlight.oplugin"
    const val IPV6_URL =
        "https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/ipv6/opaldesk-ipv6.oplugin"
    internal fun repositoryUrl(id: String): String {
        if (io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id.values().none { it.value == id }) {
            throw IOException("Unknown official plugin")
        }
        return "https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/$id/opaldesk-$id.oplugin"
    }
    private val repositoryPaths = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id.values().map { repositoryUrl(it.value) }.flatMap {
        listOf(URI(it).rawPath, URI(it + ".manifest").rawPath)
    }.toSet()
    private val allowedHosts = setOf("github.com", "release-assets.githubusercontent.com",
        "objects.githubusercontent.com", "github-releases.githubusercontent.com")

    internal fun allowed(uri: URI): Boolean =
        uri.scheme == "https" && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) && uri.fragment == null &&
            (uri.host in allowedHosts || (uri.host == "raw.githubusercontent.com" &&
                uri.rawPath in repositoryPaths && uri.rawQuery == null))

    // Only a selected mirror may wrap an already validated official URL.
    internal fun routedUrl(url: String, route: DownloadRoute): URI {
        val official = URI(url)
        if (!allowed(official)) throw IOException("Untrusted plugin source")
        return if (route == DownloadRoute.DIRECT) official else URI(route.proxyPrefix + url)
    }

    internal fun allowedForRoute(uri: URI, route: DownloadRoute, original: String): Boolean {
        if (allowed(uri)) return true
        if (route == DownloadRoute.DIRECT) return false
        return uri.scheme == "https" && uri.host == route.proxyHost && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) && uri.fragment == null &&
            uri == routedUrl(original, route)
    }

    private class NotPublished : IOException("not_published")

    enum class Channel { REPOSITORY, LEGACY }
    data class PublishedManifest(val header: ByteArray, val channel: Channel)

    internal fun assetUrl(id: String, channel: Channel): String {
        val descriptor = OfficialPluginCatalog.find(id) ?: throw IOException("Unknown official plugin")
        return if (channel == Channel.REPOSITORY) descriptor.releaseUrl else descriptor.legacyReleaseUrl
    }

    suspend fun download(ctx: Context, id: String, channel: Channel, route: DownloadRoute, progress: (Int?) -> Unit): File {
        val descriptor = OfficialPluginCatalog.find(id) ?: throw IOException("Unknown official plugin")
        // Never switch sources after a signed manifest has been selected.
        return try {
            downloadFrom(ctx, id, assetUrl(id, channel), descriptor.maxDownloadBytes, route, progress)
        } catch (_: NotPublished) {
            throw IOException("release_changed")
        }
    }

    suspend fun manifest(ctx: Context, id: String, route: DownloadRoute): PublishedManifest {
        val descriptor = OfficialPluginCatalog.find(id) ?: throw IOException("Unknown official plugin")
        suspend fun from(channel: Channel): PublishedManifest {
            val file = downloadFrom(ctx, id, assetUrl(id, channel) + ".manifest", 2048L, route) {}
            try { return PublishedManifest(file.readBytes(), channel) } finally { file.delete() }
        }
        return try {
            from(Channel.REPOSITORY)
        } catch (_: NotPublished) {
            if (descriptor.key.connector != null) throw NotPublished()
            from(Channel.LEGACY)
        }
    }

    private suspend fun downloadFrom(ctx: Context, id: String, url: String, maxBytes: Long, route: DownloadRoute, progress: (Int?) -> Unit): File {
        val file = File.createTempFile("$id-", ".oplugin", ctx.cacheDir)
        try {
            var uri = routedUrl(url, route)
            repeat(5) {
                currentCoroutineContext().ensureActive()
                if (!allowedForRoute(uri, route, url)) throw IOException("Untrusted plugin redirect")
                val conn = uri.toURL().openConnection() as HttpsURLConnection
                try {
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 15_000
                    conn.useCaches = false
                    conn.setRequestProperty("Cache-Control", "no-cache")
                    val status = conn.responseCode
                    if (status in listOf(301, 302, 303, 307, 308)) {
                        val target = conn.getHeaderField("Location") ?: throw IOException("Missing redirect")
                        uri = uri.resolve(target)
                        return@repeat
                    }
                    if (status == 404) throw NotPublished()
                    if (status != 200) throw IOException("HTTP $status")
                    val size = conn.contentLengthLong
                    if (size > maxBytes || size == 0L) throw IOException("Invalid plugin size")
                    var count = 0L
                    conn.inputStream.use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                count += n
                                if (count > maxBytes) throw IOException("Plugin too large")
                                output.write(buffer, 0, n)
                                progress(if (size > 0) ((count * 100 / size).toInt()).coerceIn(0, 100) else null)
                            }
                        }
                    }
                    if (count == 0L || (size > 0 && count != size)) throw IOException("Incomplete plugin")
                    return file
                } finally { conn.disconnect() }
            }
            throw IOException("Too many plugin redirects")
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }
}
