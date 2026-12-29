package com.tkleisas.athina.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String,
)

data class WebSearchResponse(
    val query: String,
    val results: List<WebSearchResult>,
    val error: String? = null,
)

data class WebPageResponse(
    val url: String,
    val title: String?,
    val text: String,
    val contentType: String? = null,
    val error: String? = null,
)

/** Network operations used by the agent's web tools. Injectable for tests/offline use. */
interface WebService {
    suspend fun search(query: String, maxResults: Int = 5): WebSearchResponse
    suspend fun fetch(url: String, maxChars: Int = 4000): WebPageResponse
}

/**
 * Keyless, dependency-free web search (DuckDuckGo HTML/Lite) and page reader.
 * Uses HttpURLConnection so it works on both JVM desktop and Android.
 * Only http/https is accepted; private/loopback addresses are refused unless
 * [allowPrivateHosts] is explicitly enabled for tests.
 */
class HttpWebService(
    private val searchEndpoints: List<String> = listOf(
        "https://html.duckduckgo.com/html/",
        "https://lite.duckduckgo.com/lite/",
    ),
    private val userAgent: String = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/124.0 Safari/537.36 Athina/0.1",
    private val apiUserAgent: String = "AthinaVoiceAssistant/0.1 (https://github.com/tkleisas/athina)",
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
    private val allowPrivateHosts: Boolean = false,
    private val searxBaseUrl: String? = System.getProperty("athina.searx.url")
        ?: System.getenv("ATHINA_SEARX_URL")?.takeIf { it.isNotBlank() }
        ?: System.getenv("SEARXNG_URL")?.takeIf { it.isNotBlank() },
    private val braveApiKey: String? = System.getProperty("athina.brave.key")
        ?: System.getenv("ATHINA_BRAVE_SEARCH_KEY")?.takeIf { it.isNotBlank() }
        ?: System.getenv("BRAVE_SEARCH_API_KEY")?.takeIf { it.isNotBlank() },
) : WebService {

    override suspend fun search(query: String, maxResults: Int): WebSearchResponse = withContext(Dispatchers.IO) {
        val q = query.trim()
        val limit = maxResults.coerceIn(1, 10)
        if (q.isEmpty()) return@withContext WebSearchResponse(q, emptyList(), "Search query is empty.")
        val errors = mutableListOf<String>()

        // 1) Optional high-quality providers when configured by the user.
        if (!braveApiKey.isNullOrBlank()) {
            val brave = searchBrave(q, limit, braveApiKey.trim())
            if (brave.results.isNotEmpty()) return@withContext WebSearchResponse(q, brave.results)
            brave.error?.let { errors += "Brave: $it" }
        }
        if (!searxBaseUrl.isNullOrBlank()) {
            val searx = searchSearx(q, limit, searxBaseUrl.trimEnd('/'))
            if (searx.results.isNotEmpty()) return@withContext WebSearchResponse(q, searx.results)
            searx.error?.let { errors += "SearXNG: $it" }
        }

        // 2) DuckDuckGo HTML/Lite (general web results when reachable; some networks get a challenge page).
        for (endpoint in searchEndpoints) {
            val separator = if (endpoint.contains('?')) "&" else "?"
            val url = endpoint + separator + "q=" + URLEncoder.encode(q, "UTF-8") + "&kl=wt-wt"
            val response = requestText(
                url = url,
                accept = "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5",
                maxBytes = 1_500_000,
                manualRedirects = 4,
                allowPrivate = allowPrivateHosts,
            )
            if (response.error != null) {
                errors += response.error
                continue
            }
            if (response.status == 202 || response.body.contains("anomaly", ignoreCase = true)) {
                errors += "DuckDuckGo challenge page (HTTP ${response.status})"
                break
            }
            val results = parseDuckDuckGoResults(response.body, endpoint)
                .distinctBy { it.url }
                .take(limit)
            if (results.isNotEmpty()) return@withContext WebSearchResponse(q, results)
            errors += "DuckDuckGo returned no parsed results (HTTP ${response.status})"
        }

        // 3) Keyless fallback: DuckDuckGo instant answers + Wikipedia + Google News RSS.
        val combined = aggregateKeylessSearch(q, limit)
        if (combined.results.isNotEmpty()) {
            return@withContext WebSearchResponse(q, combined.results)
        }
        WebSearchResponse(q, emptyList(), combined.error ?: errors.lastOrNull() ?: "No web search results found.")
    }

    private fun aggregateKeylessSearch(query: String, limit: Int): WebSearchResponse {
        val errors = mutableListOf<String>()
        val results = mutableListOf<WebSearchResult>()
        val seen = linkedSetOf<String>()
        fun addList(items: List<WebSearchResult>) {
            for (item in items) {
                if (results.size >= limit) break
                val key = item.url.trim().lowercase(Locale.ROOT).trimEnd('/')
                if (key.isNotEmpty() && seen.add(key)) results += item
            }
        }

        val greekQuery = query.any { it in '\u0370'..'\u03FF' || it in '\u1F00'..'\u1FFF' }
        val newsIntent = NEWS_INTENT.containsMatchIn(query)
        val wikiLangs = if (greekQuery) listOf("el", "en") else listOf("en")

        fun wikiResults(): List<WebSearchResult> {
            val all = mutableListOf<WebSearchResult>()
            for (lang in wikiLangs) {
                val url = "https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=" +
                    URLEncoder.encode(query, "UTF-8") + "&format=json&srlimit=3&utf8=1"
                val res = requestText(url, "application/json", 800_000, 3, userAgent = apiUserAgent)
                if (res.error != null) {
                    errors += "Wikipedia($lang): ${res.error}"
                    continue
                }
                all += parseWikipediaSearch(res.body, lang)
            }
            return all
        }

        fun newsResults(): List<WebSearchResult> {
            val locale = if (greekQuery) "hl=el&gl=GR&ceid=GR:el" else "hl=en-US&gl=US&ceid=US:en"
            val url = "https://news.google.com/rss/search?q=" + URLEncoder.encode(query, "UTF-8") + "&$locale"
            val res = requestText(url, "application/rss+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5", 1_500_000, 3, userAgent = apiUserAgent)
            if (res.error != null) {
                errors += "Google News: ${res.error}"
                return emptyList()
            }
            return parseGoogleNewsRss(res.body, 4)
        }

        fun instantResults(): List<WebSearchResult> {
            val url = "https://api.duckduckgo.com/?q=" + URLEncoder.encode(query, "UTF-8") +
                "&format=json&no_html=1&skip_disambig=1&t=athina"
            val res = requestText(url, "application/json", 800_000, 3, userAgent = apiUserAgent)
            if (res.error != null) {
                errors += "DuckDuckGo IA: ${res.error}"
                return emptyList()
            }
            return parseDuckDuckGoInstantAnswer(res.body, query)
        }

        val instant = instantResults()
        val wiki = wikiResults()
        val news = newsResults()
        if (newsIntent) {
            addList(news)
            addList(instant)
            addList(wiki)
        } else {
            addList(instant)
            addList(wiki)
            addList(news)
        }
        return WebSearchResponse(query, results, if (results.isEmpty()) (errors.lastOrNull() ?: "No results found.") else null)
    }

    private fun searchBrave(query: String, limit: Int, apiKey: String): WebSearchResponse {
        val url = "https://api.search.brave.com/res/v1/web/search?q=" + URLEncoder.encode(query, "UTF-8") +
            "&count=" + limit.coerceAtLeast(1).coerceAtMost(10) + "&safesearch=moderate"
        val res = requestText(
            url = url,
            accept = "application/json",
            maxBytes = 1_500_000,
            manualRedirects = 2,
            userAgent = apiUserAgent,
            extraHeaders = mapOf("X-Subscription-Token" to apiKey),
        )
        if (res.error != null) return WebSearchResponse(query, emptyList(), res.error)
        return runCatching {
            val root = Json.parseToJsonElement(res.body).jsonObject
            val items = root["web"]?.jsonObject?.get("results")?.jsonArray.orEmpty()
            val out = items.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val link = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                if (title.isBlank() || link.isBlank()) return@mapNotNull null
                val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                WebSearchResult(cleanHtmlText(title), link, cleanHtmlText(desc))
            }.take(limit)
            WebSearchResponse(query, out, if (out.isEmpty()) "No Brave results." else null)
        }.getOrElse { WebSearchResponse(query, emptyList(), it.message ?: "Brave response parse error") }
    }

    private fun searchSearx(query: String, limit: Int, baseUrl: String): WebSearchResponse {
        val url = baseUrl + "/search?q=" + URLEncoder.encode(query, "UTF-8") + "&format=json"
        val res = requestText(url, "application/json", 1_500_000, 3, userAgent = apiUserAgent, allowPrivate = true)
        if (res.error != null) return WebSearchResponse(query, emptyList(), res.error)
        return runCatching {
            val root = Json.parseToJsonElement(res.body).jsonObject
            val items = root["results"]?.jsonArray.orEmpty()
            val out = items.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val link = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                if (title.isBlank() || link.isBlank()) return@mapNotNull null
                val content = obj["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                WebSearchResult(cleanHtmlText(title), link, cleanHtmlText(content))
            }.take(limit)
            WebSearchResponse(query, out, if (out.isEmpty()) "No SearXNG results (is JSON output enabled?)." else null)
        }.getOrElse { WebSearchResponse(query, emptyList(), it.message ?: "SearXNG response parse error") }
    }

    override suspend fun fetch(url: String, maxChars: Int): WebPageResponse = withContext(Dispatchers.IO) {
        val normalized = normalizeFetchUrl(url)
            ?: return@withContext WebPageResponse(url, null, "", error = "Invalid URL. Use an http:// or https:// address.")
        val response = requestText(
            url = normalized,
            accept = "text/html,application/xhtml+xml,text/plain;q=0.9,application/json;q=0.8,*/*;q=0.5",
            maxBytes = 2_500_000,
            manualRedirects = 5,
        )
        if (response.error != null) {
            return@withContext WebPageResponse(response.finalUrl, null, "", response.contentType, response.error)
        }
        val contentType = response.contentType.orEmpty()
        val lowerType = contentType.lowercase(Locale.ROOT)
        val isHtml = lowerType.contains("html") ||
            (lowerType.isBlank() && response.body.trimStart().startsWith("<"))
        val (title, bodyText) = if (isHtml) {
            extractReadableText(response.body)
        } else {
            null to response.body.trim()
        }
        val limit = maxChars.coerceIn(300, 20_000)
        val cleaned = bodyText.trim()
        val truncated = if (cleaned.length > limit) {
            cleaned.take(limit).trimEnd() + "\n… [truncated at $limit characters]"
        } else {
            cleaned
        }
        WebPageResponse(
            url = response.finalUrl,
            title = title,
            text = truncated,
            contentType = contentType.ifBlank { null },
            error = if (truncated.isBlank()) "The page contained no readable text." else null,
        )
    }

    private data class HttpTextResponse(
        val status: Int,
        val body: String,
        val contentType: String?,
        val finalUrl: String,
        val error: String?,
    )

    private fun requestText(
        url: String,
        accept: String,
        maxBytes: Int,
        manualRedirects: Int,
        userAgent: String = this.userAgent,
        extraHeaders: Map<String, String> = emptyMap(),
        allowPrivate: Boolean = allowPrivateHosts,
    ): HttpTextResponse {
        var current = url
        var redirects = 0
        while (true) {
            val uri = runCatching { URI(current) }.getOrNull()
                ?: return HttpTextResponse(0, "", null, current, "Invalid URL: $current")
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") {
                return HttpTextResponse(0, "", null, current, "Only http:// and https:// URLs are supported.")
            }
            val host = uri.host
            if (host.isNullOrBlank()) return HttpTextResponse(0, "", null, current, "URL has no host: $current")
            if (!allowPrivate && !isPublicHost(host)) {
                return HttpTextResponse(0, "", null, current, "Refusing to open local or private network address '$host'.")
            }
            val connection = try {
                (URL(current).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                    useCaches = false
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Accept", accept)
                    setRequestProperty("Accept-Language", "en-US,en;q=0.8,el;q=0.7")
                    setRequestProperty("Accept-Encoding", "gzip")
                    extraHeaders.forEach { (key, value) -> setRequestProperty(key, value) }
                }
            } catch (t: Throwable) {
                return HttpTextResponse(0, "", null, current, t.message ?: t.javaClass.simpleName)
            }
            try {
                val status = connection.responseCode
                if (status in 300..399 && redirects < manualRedirects) {
                    val location = connection.getHeaderField("Location")
                    if (!location.isNullOrBlank()) {
                        current = runCatching { URL(URL(current), location).toString() }.getOrElse {
                            return HttpTextResponse(status, "", null, current, "Invalid redirect location: $location")
                        }
                        redirects++
                        continue
                    }
                }
                val rawStream = if (status in 200..299) connection.inputStream else connection.errorStream
                val decodedStream: InputStream? = rawStream?.let { stream ->
                    if (connection.contentEncoding?.contains("gzip", ignoreCase = true) == true) {
                        runCatching { GZIPInputStream(stream) as InputStream }.getOrElse { stream }
                    } else {
                        stream
                    }
                }
                val bytes = decodedStream?.use { readLimited(it, maxBytes) } ?: ByteArray(0)
                val contentType = connection.contentType
                val charset = parseCharset(contentType) ?: Charsets.UTF_8
                val body = String(bytes, charset)
                if (status !in 200..299) {
                    val reason = connection.responseMessage?.takeIf { it.isNotBlank() } ?: ""
                    return HttpTextResponse(status, body, contentType, current, "HTTP $status $reason".trim())
                }
                return HttpTextResponse(status, body, contentType, current, null)
            } catch (t: Throwable) {
                return HttpTextResponse(0, "", null, current, t.message ?: t.javaClass.simpleName)
            } finally {
                connection.disconnect()
            }
        }
    }

    companion object {
        private const val MAX_READ_CHUNK = 64 * 1024

        private val NEWS_INTENT = Regex(
            "(?i)\\b(latest|news|today|tomorrow|current|recent|new|price|cost|stock|weather|forecast|release|released|" +
                "who won|what happened|score|match|update|2026|2027)\\b|" +
                "τελευτα|νέα|νεα|ειδήσεις|ειδησεις|σήμερα|σημερα|τιμή|τιμη|κόστος|κοστος|καιρ|πρόγνωση|προγνωση|" +
                "κυκλοφόρησ|κυκλοφορησ|σκορ|κερδίσ|κερδισε|αποτέλεσμα|αποτελεσμα",
        )

        internal fun parseWikipediaSearch(json: String, lang: String): List<WebSearchResult> {
            val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return emptyList()
            val items = root["query"]?.jsonObject?.get("search")?.jsonArray ?: return emptyList()
            return items.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (title.isBlank()) return@mapNotNull null
                val snippet = cleanHtmlText(obj["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty())
                val encoded = URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("+", "%20")
                WebSearchResult(title, "https://$lang.wikipedia.org/wiki/$encoded", snippet)
            }
        }

        internal fun parseGoogleNewsRss(xml: String, maxResults: Int = 4): List<WebSearchResult> {
            if (xml.isBlank()) return emptyList()
            val items = Regex("""<item\b[^>]*>(.*?)</item>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .findAll(xml).map { it.groupValues[1] }.toList()
            val out = mutableListOf<WebSearchResult>()
            for (item in items) {
                val title = xmlTag(item, "title")?.let { cleanHtmlText(it) }.orEmpty()
                val link = xmlTag(item, "link")?.trim().orEmpty()
                if (title.isBlank() || link.isBlank()) continue
                val source = xmlTag(item, "source")?.let { cleanHtmlText(it) }.orEmpty()
                val description = xmlTag(item, "description")?.let { cleanHtmlText(it) }.orEmpty()
                val dateText = xmlTag(item, "pubDate")?.let { raw ->
                    runCatching {
                        val zdt = java.time.ZonedDateTime.parse(raw.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                        zdt.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH))
                    }.getOrNull() ?: raw.trim().take(16)
                }.orEmpty()
                val cleanTitle = if (source.isNotBlank() && title.endsWith(" - $source")) {
                    title.removeSuffix(" - $source").trim()
                } else {
                    title
                }
                val snippet = buildString {
                    if (description.isNotBlank()) append(description)
                    val meta = listOfNotNull(source.takeIf { it.isNotBlank() }, dateText.takeIf { it.isNotBlank() }).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        if (isNotEmpty()) append(" ")
                        append("($meta)")
                    }
                }
                out += WebSearchResult(cleanTitle, link, snippet)
                if (out.size >= maxResults) break
            }
            return out
        }

        internal fun parseDuckDuckGoInstantAnswer(json: String, query: String): List<WebSearchResult> {
            val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return emptyList()
            val out = mutableListOf<WebSearchResult>()
            val heading = root["Heading"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val abstractText = root["AbstractText"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val abstractUrl = root["AbstractURL"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val answer = root["Answer"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (abstractText.isNotBlank() && abstractUrl.isNotBlank()) {
                out += WebSearchResult(heading.ifBlank { query }, abstractUrl, abstractText)
            }
            if (answer.isNotBlank() && out.isEmpty()) {
                out += WebSearchResult(heading.ifBlank { query }, abstractUrl.ifBlank { "https://duckduckgo.com/?q=" + URLEncoder.encode(query, "UTF-8") }, answer)
            }
            val topics = root["RelatedTopics"]?.jsonArray.orEmpty()
            for (el in topics) {
                val obj = el as? JsonObject ?: continue
                val text = obj["Text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val url = obj["FirstURL"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (text.isNotBlank() && url.isNotBlank()) {
                    out += WebSearchResult(text.substringBefore(" - ").take(100), url, text)
                    if (out.size >= 3) break
                }
            }
            return out
        }

        private fun xmlTag(xml: String, tag: String): String? {
            val m = Regex("""<$tag\b[^>]*>(.*?)</$tag>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(xml) ?: return null
            var value = m.groupValues[1].trim()
            if (value.startsWith("<![CDATA[") && value.endsWith("]]>")) {
                value = value.substring(9, value.length - 3)
            }
            return decodeHtmlEntities(value)
        }

        internal fun normalizeFetchUrl(input: String): String? {
            var trimmed = input.trim().trim('"', '\'', '<', '>').trim()
            if (trimmed.isEmpty()) return null
            // Some small models echo a schema hint like "http(s) example.com" or "http(s)://example.com".
            trimmed = trimmed.replace(Regex("""^https?\(s\)\s*:?/*\s*""", RegexOption.IGNORE_CASE), "").trim()
            if (trimmed.isEmpty()) return null
            val candidate = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(trimmed)) trimmed else "https://$trimmed"
            val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            return candidate
        }

        internal fun parseCharset(contentType: String?): Charset? {
            if (contentType.isNullOrBlank()) return null
            val match = Regex("charset\\s*=\\s*[\"']?([^;\"'\\s]+)", RegexOption.IGNORE_CASE).find(contentType) ?: return null
            return runCatching { Charset.forName(match.groupValues[1]) }.getOrNull()
        }

        internal fun isPublicHost(host: String): Boolean {
            val lower = host.lowercase(Locale.ROOT).trimEnd('.')
            if (lower == "localhost" || lower.endsWith(".localhost") || lower.endsWith(".local") || lower.endsWith(".internal")) {
                return false
            }
            val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
            if (addresses.isEmpty()) return false
            return addresses.all { address -> !isPrivateAddress(address) }
        }

        private fun isPrivateAddress(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
                address.isSiteLocalAddress || address.isMulticastAddress
            ) {
                return true
            }
            val bytes = address.address
            if (address is Inet4Address && bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                if (b0 == 0) return true
                if (b0 == 100 && b1 in 64..127) return true // 100.64.0.0/10 CGNAT
                if (b0 == 192 && b1 == 0 && (bytes[2].toInt() and 0xFF) == 0) return true
                if (b0 == 198 && (b1 == 18 || b1 == 19)) return true // benchmarking range
            }
            if (address is Inet6Address && bytes.size == 16) {
                val b0 = bytes[0].toInt() and 0xFF
                if ((b0 and 0xFE) == 0xFC) return true // fc00::/7 unique local
            }
            return false
        }

        private fun readLimited(input: InputStream, maxBytes: Int): ByteArray {
            val out = ByteArrayOutputStream(minOf(maxBytes, MAX_READ_CHUNK))
            val buffer = ByteArray(MAX_READ_CHUNK)
            var total = 0
            while (total < maxBytes) {
                val toRead = minOf(buffer.size, maxBytes - total)
                val n = input.read(buffer, 0, toRead)
                if (n <= 0) break
                out.write(buffer, 0, n)
                total += n
            }
            return out.toByteArray()
        }

        /**
         * Parses result anchors/snippets from DuckDuckGo HTML (`result__a` / `result__snippet`)
         * or Lite (`result-link` / `result-snippet`) pages.
         */
        internal fun parseDuckDuckGoResults(html: String, baseUrl: String = "https://html.duckduckgo.com/html/"): List<WebSearchResult> {
            if (html.isBlank()) return emptyList()
            val anchorRegex = Regex("""<a\b([^>]*)>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val resultAnchors = anchorRegex.findAll(html).filter { match ->
                val classes = Regex("""class\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
                    .find(match.groupValues[1])?.groupValues?.get(1).orEmpty()
                classes.contains("result__a") || classes.contains("result-link")
            }.toList()
            val results = mutableListOf<WebSearchResult>()
            for ((index, match) in resultAnchors.withIndex()) {
                val attrs = match.groupValues[1]
                val href = Regex("""href\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
                    .find(attrs)?.groupValues?.get(1).orEmpty()
                val url = decodeDuckDuckGoUrl(href, baseUrl)
                if (url.isNullOrBlank() || !url.startsWith("http://") && !url.startsWith("https://")) continue
                if (url.contains("duckduckgo.com/y.js") || url.contains("duckduckgo.com/l/?uddg=")) continue
                val title = cleanHtmlText(match.groupValues[2])
                if (title.isBlank()) continue
                val nextStart = resultAnchors.getOrNull(index + 1)?.range?.first ?: html.length
                val chunk = if (match.range.last + 1 <= nextStart) html.substring(match.range.last + 1, nextStart) else ""
                val snippet = parseSnippet(chunk)
                results += WebSearchResult(title = title, url = url, snippet = snippet)
            }
            return results
        }

        private fun decodeDuckDuckGoUrl(href: String, baseUrl: String): String? {
            val raw = decodeHtmlEntities(href.trim())
            if (raw.isBlank()) return null
            val absolute = when {
                raw.startsWith("//") -> "https:$raw"
                raw.startsWith("/") -> "https://duckduckgo.com$raw"
                else -> raw
            }
            val uri = runCatching { URI(absolute) }.getOrNull() ?: return raw
            if (uri.host?.contains("duckduckgo.com", ignoreCase = true) == true) {
                val query = uri.rawQuery.orEmpty()
                val uddg = query.split('&').firstOrNull { it.startsWith("uddg=") }?.substringAfter("uddg=")
                if (!uddg.isNullOrBlank()) {
                    val decoded = runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrNull()
                    if (!decoded.isNullOrBlank()) return decoded
                }
            }
            if (raw.startsWith("//") || raw.startsWith("/")) {
                return runCatching { URL(URL(baseUrl), raw).toString() }.getOrNull() ?: raw
            }
            return raw
        }

        private fun parseSnippet(chunk: String): String {
            if (chunk.isBlank()) return ""
            val snippetRegex = Regex(
                """<(?:a|div|td|span)\b[^>]*class\s*=\s*["'][^"']*(?:result__snippet|result-snippet)[^"']*["'][^>]*>(.*?)</(?:a|div|td|span)>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            )
            val inner = snippetRegex.find(chunk)?.groupValues?.get(1) ?: return ""
            return cleanHtmlText(inner)
        }

        internal fun extractReadableText(html: String): Pair<String?, String> {
            val title = Regex("""<title\b[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.get(1)?.let { cleanHtmlText(it) }?.takeIf { it.isNotBlank() }
            var cleaned = html
            cleaned = cleaned.replace(Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL), " ")
            val blockTags = listOf("script", "style", "noscript", "svg", "template", "iframe", "canvas", "nav", "footer", "aside", "form")
            for (tag in blockTags) {
                cleaned = cleaned.replace(
                    Regex("""<$tag\b[^>]*>.*?</$tag\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
                    " ",
                )
            }
            cleaned = cleaned.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            cleaned = cleaned.replace(Regex("""</?(?:p|div|section|article|main|h[1-6]|li|ul|ol|tr|table|blockquote|pre|header|figure|figcaption)\b[^>]*>""", RegexOption.IGNORE_CASE), "\n")
            cleaned = cleaned.replace(Regex("""<[^>]+>"""), " ")
            cleaned = decodeHtmlEntities(cleaned)
            val lines = cleaned.lines().map { line ->
                line.replace('\u00A0', ' ').replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").trim()
            }.filter { it.isNotEmpty() }
            val text = lines.joinToString("\n").replace(Regex("\\n{3,}"), "\n\n").trim()
            return title to text
        }

        internal fun cleanHtmlText(fragment: String): String {
            val noTags = fragment.replace(Regex("""<[^>]+>"""), " ")
            return decodeHtmlEntities(noTags)
                .replace('\u00A0', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        internal fun decodeHtmlEntities(text: String): String {
            if (!text.contains('&')) return text
            var result = text
            val numeric = Regex("""&#(x[0-9a-fA-F]+|\d+);""")
            result = numeric.replace(result) { match ->
                val raw = match.groupValues[1]
                val code = if (raw.startsWith("x", ignoreCase = true)) raw.substring(1).toIntOrNull(16) else raw.toIntOrNull()
                if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else match.value
            }
            if (!result.contains('&')) return result
            val named = mapOf(
                "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
                "ndash" to "–", "mdash" to "—", "hellip" to "…", "laquo" to "«", "raquo" to "»",
                "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
                "copy" to "©", "reg" to "®", "trade" to "™", "euro" to "€", "pound" to "£",
                "deg" to "°", "middot" to "·", "bull" to "•", "times" to "×", "divide" to "÷",
                "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε",
                "zeta" to "ζ", "eta" to "η", "theta" to "θ", "iota" to "ι", "kappa" to "κ",
                "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "omicron" to "ο",
                "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ",
                "phi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
            )
            val namedRegex = Regex("""&([a-zA-Z][a-zA-Z0-9]+);""")
            result = namedRegex.replace(result) { match ->
                named[match.groupValues[1].lowercase(Locale.ROOT)] ?: match.value
            }
            return result
        }
    }
}
