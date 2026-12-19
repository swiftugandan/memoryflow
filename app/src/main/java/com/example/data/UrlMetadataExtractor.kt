package com.example.data

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

data class ScrapedUrlMetadata(
    val url: String,
    val domain: String,
    val title: String?,
    val description: String?,
    val imageUrl: String?,
    val readableText: String?
)

class UrlMetadataExtractor(
    private val client: OkHttpClient = buildSafeHttpClient()
) {

    suspend fun extract(url: String): ScrapedUrlMetadata = withContext(Dispatchers.IO) {
        val domain = extractDomain(url)
        if (!isPublicWebUrl(url)) {
            return@withContext ScrapedUrlMetadata(url, domain, null, null, null, null)
        }
        try {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
                )
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.8")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext ScrapedUrlMetadata(url, domain, null, null, null, null)
                }
                val contentType = response.header("Content-Type")?.lowercase().orEmpty()
                if (!isSupportedTextContentType(contentType)) {
                    return@withContext ScrapedUrlMetadata(url, domain, null, null, null, null)
                }

                val html = response.body?.byteStream()?.use { stream ->
                    readBoundedUtf8(stream, MAX_HTML_BYTES)
                }.orEmpty()
                if (html.isBlank()) {
                    return@withContext ScrapedUrlMetadata(url, domain, null, null, null, null)
                }

                val finalUrl = response.request.url.toString()
                val ogTitle = extractMetaContent(html, "og:title")
                val pageTitle = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(::cleanHtmlText)
                val title = (ogTitle ?: pageTitle)?.take(180)
                val description = (extractMetaContent(html, "og:description")
                    ?: extractMetaContent(html, "description"))?.take(400)
                val rawImage = extractMetaContent(html, "og:image")
                val imageUrl = resolveImageUrl(finalUrl, rawImage)
                val readableText = extractReadableBody(html).take(6_000).ifBlank { null }

                ScrapedUrlMetadata(
                    url = url,
                    domain = domain,
                    title = title,
                    description = description,
                    imageUrl = imageUrl,
                    readableText = readableText
                )
            }
        } catch (_: Exception) {
            ScrapedUrlMetadata(url, domain, null, null, null, null)
        }
    }

    private fun extractMetaContent(html: String, key: String): String? {
        val escaped = Regex.escape(key)
        val patternA = Regex(
            """<meta[^>]+(?:property|name)\s*=\s*["']$escaped["'][^>]+content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        val patternB = Regex(
            """<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+(?:property|name)\s*=\s*["']$escaped["']""",
            RegexOption.IGNORE_CASE
        )
        val raw = patternA.find(html)?.groupValues?.getOrNull(1)
            ?: patternB.find(html)?.groupValues?.getOrNull(1)
            ?: return null
        return cleanHtmlText(raw).takeIf { it.isNotBlank() }
    }

    private fun extractReadableBody(html: String): String {
        val primaryRegion = ARTICLE_MAIN_REGEX.find(html)?.groupValues?.getOrNull(2)
            ?.takeIf { it.length >= 250 }
            ?: html
        return primaryRegion
            .replace(HTML_COMMENT_REGEX, " ")
            .replace(SCRIPT_STYLE_REGEX, " ")
            .replace(TAG_REGEX, " ")
            .let(::cleanHtmlText)
    }

    internal fun cleanHtmlText(input: String): String {
        val withNamed = input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&rdquo;", "”")
            .replace("&ldquo;", "“")
            .replace("&hellip;", "…")
        val withNumeric = NUMERIC_ENTITY_REGEX.replace(withNamed) { match ->
            val raw = match.groupValues[1]
            val codePoint = if (raw.startsWith("x", ignoreCase = true)) {
                raw.drop(1).toIntOrNull(16)
            } else {
                raw.toIntOrNull(10)
            }
            if (codePoint != null && codePoint in 32..0x10FFFF) {
                runCatching { String(Character.toChars(codePoint)) }.getOrDefault(" ")
            } else {
                " "
            }
        }
        return withNumeric.replace(WHITESPACE_REGEX, " ").trim()
    }

    private fun resolveImageUrl(baseUrl: String, candidate: String?): String? {
        val raw = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val resolved = when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> {
                val parsed = baseUrl.toHttpUrlOrNull() ?: return null
                "${parsed.scheme}://${parsed.host}$raw"
            }
            else -> null
        }
        return resolved?.takeIf { isPublicWebUrl(it) }
    }

    companion object {
        const val MAX_HTML_BYTES = 180_000

        private val URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
        private val TITLE_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val ARTICLE_MAIN_REGEX = Regex(
            """<(article|main)[^>]*>(.*?)</\1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val HTML_COMMENT_REGEX = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
        private val SCRIPT_STYLE_REGEX = Regex(
            """<(script|style|noscript|svg|header|footer|nav|aside)[^>]*>.*?</\1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val TAG_REGEX = Regex("""<[^>]+>""")
        private val NUMERIC_ENTITY_REGEX = Regex("""&#(x[0-9a-fA-F]+|[0-9]+);""")
        private val WHITESPACE_REGEX = Regex("""\s+""")

        fun buildSafeHttpClient(): OkHttpClient {
            val publicOnlyDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (isBlockedHostName(hostname)) {
                        throw UnknownHostException("Blocked non-public host: $hostname")
                    }
                    val resolved = Dns.SYSTEM.lookup(hostname)
                    val allowed = resolved.filter { isPublicInetAddress(it) }
                    if (allowed.isEmpty()) {
                        throw UnknownHostException("No public IP addresses resolved for $hostname")
                    }
                    return allowed
                }
            }
            return OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .dns(publicOnlyDns)
                .build()
        }

        fun isPublicWebUrl(url: String?): Boolean {
            val parsed = url?.trim()?.toHttpUrlOrNull() ?: return false
            if (parsed.scheme != "http" && parsed.scheme != "https") return false
            val host = parsed.host.lowercase()
            if (host.isBlank() || isBlockedHostName(host)) return false
            if (isNumericIpLiteral(host)) {
                val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
                return isPublicInetAddress(addr)
            }
            return host.contains('.')
        }

        internal fun isSupportedTextContentType(contentTypeHeader: String?): Boolean {
            if (contentTypeHeader.isNullOrBlank()) return true
            val mediaType = contentTypeHeader.substringBefore(';').trim().lowercase()
            return mediaType == "text/html" ||
                mediaType == "application/xhtml+xml" ||
                mediaType == "text/plain"
        }

        internal fun readBoundedUtf8(input: InputStream, maxBytes: Int): String {
            val out = ByteArrayOutputStream(minOf(maxBytes, 16_384))
            val buffer = ByteArray(8_192)
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read <= 0) break
                out.write(buffer, 0, read)
                remaining -= read
            }
            return out.toString(Charsets.UTF_8.name())
        }

        internal fun isBlockedHostName(rawHost: String): Boolean {
            val host = rawHost.trim().lowercase().trimEnd('.')
            if (host.isEmpty()) return true
            if (host == "localhost" || host == "ip6-localhost" || host == "metadata.google.internal") return true
            if (host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return true
            return false
        }

        private fun isNumericIpLiteral(host: String): Boolean {
            if (host.contains(':')) return true
            return host.all { it.isDigit() || it == '.' }
        }

        internal fun isPublicInetAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
            ) {
                return false
            }
            val bytes = addr.address
            if (bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                // Block 100.64.0.0/10 (CGNAT), 0.0.0.0/8, 169.254.0.0/16, 192.0.0.0/24, 198.18.0.0/15
                if (b0 == 0 || b0 == 127) return false
                if (b0 == 100 && b1 in 64..127) return false
                if (b0 == 169 && b1 == 254) return false
                if (b0 == 198 && (b1 == 18 || b1 == 19)) return false
            } else if (bytes.size == 16) {
                val first = bytes[0].toInt() and 0xFF
                // Block Unique Local IPv6 (fc00::/7)
                if ((first and 0xFE) == 0xFC) return false
            }
            return true
        }

        fun extractFirstUrl(text: String?): String? {
            if (text.isNullOrBlank()) return null
            return URL_REGEX.find(text)?.value?.trimEnd('.', ',', ';', ')', ']')
        }

        fun extractDomain(url: String): String {
            return runCatching {
                url.toHttpUrlOrNull()?.host?.removePrefix("www.")?.lowercase()
                    ?: Uri.parse(url).host?.removePrefix("www.")?.lowercase()
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "web"
        }
    }
}
