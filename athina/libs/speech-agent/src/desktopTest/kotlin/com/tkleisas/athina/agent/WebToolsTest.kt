package com.tkleisas.athina.agent

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.InetSocketAddress
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebToolsTest {
    private fun toolContext() = ToolContext { _, _ -> }

    private fun args(action: String, text: String? = null): JsonObject {
        val map = buildMap {
            put("action", action)
            if (text != null) put("text", text)
        }
        return Json.parseToJsonElement(JsonObject(map.mapValues { (_, v) -> kotlinx.serialization.json.JsonPrimitive(v) }).toString()) as JsonObject
    }

    @Test
    fun parsesDuckDuckGoHtmlAndRedirectUrls() {
        val html = """
            <div class="result">
              <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fkrikri&amp;rut=abc">Krikri &amp; Greek</a>
              <a class="result__snippet" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fkrikri">Greek LLM <b>details</b></a>
            </div>
            <div class="result">
              <a rel="nofollow" class="result__a" href="https://example.com/other">Second result</a>
              <div class="result__snippet">Snippet two</div>
            </div>
        """.trimIndent()
        val results = HttpWebService.parseDuckDuckGoResults(html)
        assertEquals(2, results.size)
        assertEquals("Krikri & Greek", results[0].title)
        assertEquals("https://example.org/krikri", results[0].url)
        assertEquals("Greek LLM details", results[0].snippet)
        assertEquals("https://example.com/other", results[1].url)
        assertEquals("Snippet two", results[1].snippet)
    }

    @Test
    fun extractsReadableTextFromHtml() {
        val html = """
            <html><head><title>Test &amp; Page</title><style>body{color:red}</style>
            <script>alert('x')</script></head>
            <body><nav>Home Menu</nav><h1>Hello</h1><p>First&nbsp;paragraph &amp; more.</p>
            <footer>Footer junk</footer></body></html>
        """.trimIndent()
        val (title, text) = HttpWebService.extractReadableText(html)
        assertEquals("Test & Page", title)
        assertTrue(text.contains("Hello"), text)
        assertTrue(text.contains("First paragraph & more."), text)
        assertTrue(!text.contains("alert"), text)
        assertTrue(!text.contains("color:red"), text)
        assertTrue(!text.contains("Footer junk"), text)
    }

    @Test
    fun normalizesUrlsAndBlocksPrivateHosts() {
        assertEquals("https://example.com/page", HttpWebService.normalizeFetchUrl("example.com/page"))
        assertEquals("http://example.com", HttpWebService.normalizeFetchUrl("http://example.com"))
        assertEquals("https://example.com", HttpWebService.normalizeFetchUrl("http(s) example.com"))
        assertEquals("https://example.com/path", HttpWebService.normalizeFetchUrl("http(s)://example.com/path"))
        assertNull(HttpWebService.normalizeFetchUrl("ftp://example.com/file"))
        assertNull(HttpWebService.normalizeFetchUrl(""))
        assertTrue(!HttpWebService.isPublicHost("127.0.0.1"))
        assertTrue(!HttpWebService.isPublicHost("localhost"))
        assertTrue(!HttpWebService.isPublicHost("192.168.1.1"))
        assertTrue(!HttpWebService.isPublicHost("10.0.0.1"))
        assertTrue(HttpWebService.isPublicHost("8.8.8.8"))
    }

    @Test
    fun searchesAndFetchesAgainstLocalHttpServer() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val queries = AtomicInteger(0)
        server.createContext("/search") { exchange ->
            val query = exchange.requestURI.rawQuery.orEmpty()
            if (query.contains("q=")) queries.incrementAndGet()
            val body = """
                <a class="result__a" href="http://127.0.0.1:${server.address.port}/page">Greek model result</a>
                <a class="result__snippet" href="#">A snippet about the Greek model</a>
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=UTF-8")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/page") { exchange ->
            val body = "<html><head><title>Page Title</title><script>bad()</script></head><body><p>Useful page text</p></body></html>".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "/page")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val web = HttpWebService(
                searchEndpoints = listOf("$base/search"),
                allowPrivateHosts = true,
                connectTimeoutMs = 2_000,
                readTimeoutMs = 5_000,
            )
            val search = web.search("Krikri Greek", 3)
            assertTrue(queries.get() == 1, "search endpoint was not called")
            assertNull(search.error, search.error)
            assertEquals(1, search.results.size)
            assertEquals("Greek model result", search.results[0].title)
            assertEquals("$base/page", search.results[0].url)
            assertEquals("A snippet about the Greek model", search.results[0].snippet)

            val page = web.fetch("$base/redirect", 4000)
            assertNull(page.error, page.error)
            assertEquals("$base/page", page.url)
            assertEquals("Page Title", page.title)
            assertTrue(page.text.contains("Useful page text"), page.text)
            assertTrue(!page.text.contains("bad()"), page.text)

            val blocked = HttpWebService(connectTimeoutMs = 1_000, readTimeoutMs = 1_000).fetch("$base/page")
            assertNotNull(blocked.error)
            assertTrue(blocked.error.contains("Refusing", ignoreCase = true), blocked.error)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun utilityToolWebSearchAndFetchUseInjectedService() = runBlocking {
        val file = File.createTempFile("athina-web-unused", ".json")
        try {
            val fake = object : WebService {
                override suspend fun search(query: String, maxResults: Int): WebSearchResponse =
                    WebSearchResponse(
                        query,
                        listOf(
                            WebSearchResult("Krikri 8B result", "https://example.org/krikri", "A Greek Llama model"),
                            WebSearchResult("Second", "https://example.com/two", "More info"),
                        ),
                    )

                override suspend fun fetch(url: String, maxChars: Int): WebPageResponse =
                    WebPageResponse(url, "Example Page", "Readable page body for $url", "text/html")
            }
            val tool = BuiltinTools.create(MemoryStore(file), webService = fake).single()
            assertEquals("Searching the web", tool.title(args("web_search", "test")))
            assertEquals("Reading web page", tool.title(args("web_fetch", "https://example.org")))

            val search = tool.execute(args("web_search", "Krikri Greek"), toolContext())
            assertTrue(search.output.contains("Krikri 8B result"), search.output)
            assertTrue(search.output.contains("https://example.org/krikri"), search.output)
            assertTrue(search.output.contains("A Greek Llama model"), search.output)
            assertTrue(search.output.contains("Current local date/time:"), search.output)
            assertEquals("Found 2 results", search.summary)

            val fetch = tool.execute(args("web_fetch", "https://example.org/krikri"), toolContext())
            assertTrue(fetch.output.contains("Example Page"), fetch.output)
            assertTrue(fetch.output.contains("Readable page body"), fetch.output)
            assertTrue(fetch.summary.startsWith("Read Example Page"), fetch.summary)

            val greekSearch = tool.execute(args("web_search", "ειδήσεις"), ToolContext(language = "el") { _, _ -> })
            assertTrue(greekSearch.output.contains("Αποτελέσματα αναζήτησης"), greekSearch.output)
            assertTrue(greekSearch.output.contains("στα ελληνικά"), greekSearch.output)

            val missingQuery = tool.execute(args("web_search"), toolContext())
            assertTrue(missingQuery.output.contains("required", ignoreCase = true), missingQuery.output)

            val emptyFake = object : WebService {
                override suspend fun search(query: String, maxResults: Int) = WebSearchResponse(query, emptyList(), "offline")
                override suspend fun fetch(url: String, maxChars: Int) = WebPageResponse(url, null, "", error = "timeout")
            }
            val offlineTool = BuiltinTools.create(MemoryStore(file), webService = emptyFake).single()
            val noResults = offlineTool.execute(args("web_search", "nothing"), toolContext())
            assertTrue(noResults.output.contains("No web search results"), noResults.output)
            val failedFetch = offlineTool.execute(args("web_fetch", "https://example.org"), toolContext())
            assertTrue(failedFetch.output.contains("Could not open web page"), failedFetch.output)
        } finally {
            file.delete()
        }
    }

    @Test
    fun parsesWikipediaNewsAndInstantAnswers() {
        val wiki = """
            {"query":{"search":[
              {"title":"Αθήνα","snippet":"Η <span class=\"searchmatch\">Αθήνα</span> είναι η πρωτεύουσα."},
              {"title":"Athens","snippet":"Capital of Greece"}
            ]}}
        """.trimIndent()
        val wikiResults = HttpWebService.parseWikipediaSearch(wiki, "el")
        assertEquals(2, wikiResults.size)
        assertEquals("Αθήνα", wikiResults[0].title)
        assertTrue(wikiResults[0].url.startsWith("https://el.wikipedia.org/wiki/"))
        assertEquals("Η Αθήνα είναι η πρωτεύουσα.", wikiResults[0].snippet)

        val rss = """
            <rss><channel>
              <item><title>Greek AI model released - Example News</title>
                <link>https://news.example.com/article</link>
                <pubDate>Tue, 29 Dec 2026 10:30:00 GMT</pubDate>
                <description>&lt;p&gt;New &lt;b&gt;Greek&lt;/b&gt; model details&lt;/p&gt;</description>
                <source url="https://news.example.com">Example News</source>
              </item>
            </channel></rss>
        """.trimIndent()
        val newsResults = HttpWebService.parseGoogleNewsRss(rss)
        assertEquals(1, newsResults.size)
        assertEquals("Greek AI model released", newsResults[0].title)
        assertEquals("https://news.example.com/article", newsResults[0].url)
        assertTrue(newsResults[0].snippet.contains("New Greek model details"), newsResults[0].snippet)
        assertTrue(newsResults[0].snippet.contains("Example News"), newsResults[0].snippet)
        assertTrue(newsResults[0].snippet.contains("2026-12-29"), newsResults[0].snippet)

        val ia = """
            {"Heading":"Athens","AbstractText":"Athens is the capital of Greece.","AbstractURL":"https://en.wikipedia.org/wiki/Athens",
             "RelatedTopics":[{"Text":"Attica - region","FirstURL":"https://example.org/attica"}]}
        """.trimIndent()
        val iaResults = HttpWebService.parseDuckDuckGoInstantAnswer(ia, "Athens")
        assertEquals(2, iaResults.size)
        assertEquals("Athens is the capital of Greece.", iaResults[0].snippet)
        assertEquals("https://en.wikipedia.org/wiki/Athens", iaResults[0].url)
        assertEquals("Attica", iaResults[1].title)
    }

    @Test
    fun dateTimeContextIsCompactAndDeterministic() {
        val zdt = ZonedDateTime.of(2026, 12, 29, 23, 5, 0, 0, ZoneId.of("Europe/Athens"))
        assertEquals("Current local date/time: 2026-12-29 23:05 (Europe/Athens), Tuesday", currentDateTimeContext(zdt))
    }
}
