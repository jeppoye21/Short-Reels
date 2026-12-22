package com.example.dramafren

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import java.net.URLEncoder
import org.json.JSONObject

class DramaFrenProvider : MainAPI() {
    override var mainUrl = "https://dramabox.dramafren.org"
    override var name = "DramaFren (DramaBox)"
    override var supportedTypes = setOf(TvType.AsianDrama, TvType.TvSeries)
    override var lang = "en"
    override var hasMainPage = true

    private val cdnHosts = listOf(
        "https://cdn-dramabox.dramafren.org",
        "https://cdn-dramaboxv2.dramafren.org",
        "https://cdn-dramaboxv3.dramafren.org"
    )

    private val defaultHeaders = mapOf(
        "Accept" to "application/json, text/plain, */*",
        "Referer" to "$mainUrl/",
        "User-Agent" to "Mozilla/5.0 (Android 14; Mobile; rv:125.0) Gecko/125.0 Firefox/125.0"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = app.get(mainUrl, headers = defaultHeaders).document
        val items = doc.select("a[href*='page-detail'], a[href*='page-watch']").mapNotNull { el ->
            val href = fixUrlNull(el.attr("href")) ?: return@mapNotNull null
            val title = el.selectFirst("h2, h3, .title")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() } ?: el.attr("title").trim()
            if (title.isBlank()) return@mapNotNull null

            val poster = fixUrlNull(el.selectFirst("img")?.attr("src"))
            newTvSearchResponse(title, href, TvType.AsianDrama) {
                this.posterUrl = poster
            }
        }.distinctBy { it.url }

        return newHomePageResponse(HomePageList("Featured Dramas", items))
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val searchUrl = "$mainUrl/index.php?page=search&q=$encoded"
        val doc = app.get(searchUrl, headers = defaultHeaders).document

        return doc.select("a[href*='page-detail'], a[href*='page-watch']").mapNotNull { el ->
            val href = fixUrlNull(el.attr("href")) ?: return@mapNotNull null
            val title = el.selectFirst("h2, h3, .title")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() } ?: el.attr("title").trim()
            if (title.isBlank()) return@mapNotNull null

            val poster = fixUrlNull(el.selectFirst("img")?.attr("src"))
            newTvSearchResponse(title, href, TvType.AsianDrama) {
                this.posterUrl = poster
            }
        }.distinctBy { it.url }
    }

    override suspend fun load(url: String): LoadResponse {
        val doc = app.get(url, headers = defaultHeaders).document
        val title = doc.selectFirst("h1, h2")?.text()?.trim()?.ifEmpty { null } ?: "DramaBox Series"
        val poster = fixUrlNull(doc.selectFirst("meta[property='og:image']")?.attr("content"))
            ?: fixUrlNull(doc.selectFirst("img[src*='dramaboxdb']")?.attr("src"))
        val plot = doc.selectFirst("meta[name='description']")?.attr("content")

        val episodes = doc.select("a[href*='page-watch']").mapNotNull { el ->
            val epHref = fixUrlNull(el.attr("href")) ?: return@mapNotNull null
            val epNum = Regex("[?&]ep=(\\d+)").find(epHref)?.groupValues?.get(1)?.toIntOrNull()
                ?: return@mapNotNull null
            newEpisode(epHref) {
                this.name = "Episode $epNum"
                this.episode = epNum
            }
        }.distinctBy { it.episode }.sortedBy { it.episode }

        return newTvSeriesLoadResponse(title, url, TvType.AsianDrama, episodes) {
            this.posterUrl = poster
            this.plot = plot
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val id = Regex("[?&]id=([^&]+)").find(data)?.groupValues?.get(1) ?: return false
        val ep = Regex("[?&]ep=(\\d+)").find(data)?.groupValues?.get(1) ?: "1"
        val langParam = Regex("[?&]lang=([^&]+)").find(data)?.groupValues?.get(1) ?: "en"

        val emittedUrls = mutableSetOf<String>()
        var foundAny = false

        for (sv in 1..3) {
            for (host in cdnHosts) {
                try {
                    val apiUrl = "$host/index.php?action=get_video&id=$id&ep=$ep&lang=$langParam&sv=$sv"
                    val responseText = app.get(apiUrl, headers = defaultHeaders).text
                    val json = JSONObject(responseText)
                    if (!json.optBoolean("ok", false)) continue

                    val isHls = json.optBoolean("isHls", false)
                    val mainVideoUrl = json.optString("videoUrl", "").trim()

                    val qualities = json.optJSONArray("qualities")
                    if (qualities != null && qualities.length() > 0) {
                        for (i in 0 until qualities.length()) {
                            val qObj = qualities.optJSONObject(i) ?: continue
                            val qUrl = qObj.optString("url", "").trim()
                            val qLabel = qObj.optString("quality", "Default").trim()
                            if (qUrl.isBlank() || !emittedUrls.add(qUrl)) continue

                            val type = if (isHls || qUrl.contains(".m3u8")) {
                                ExtractorLinkType.M3U8
                            } else {
                                ExtractorLinkType.VIDEO
                            }

                            callback.invoke(
                                newExtractorLink(
                                    source = name,
                                    name = "SV$sv • $qLabel",
                                    url = qUrl,
                                    type = type
                                ) {
                                    this.referer = "$mainUrl/"
                                    this.headers = defaultHeaders
                                    this.quality = parseQuality(qLabel)
                                }
                            )
                            foundAny = true
                        }
                    }

                    if (mainVideoUrl.isNotBlank() && emittedUrls.add(mainVideoUrl)) {
                        val type = if (isHls || mainVideoUrl.contains(".m3u8")) {
                            ExtractorLinkType.M3U8
                        } else {
                            ExtractorLinkType.VIDEO
                        }
                        callback.invoke(
                            newExtractorLink(
                                source = name,
                                name = "SV$sv • Auto",
                                url = mainVideoUrl,
                                type = type
                            ) {
                                this.referer = "$mainUrl/"
                                this.headers = defaultHeaders
                                this.quality = Qualities.Unknown.value
                            }
                        )
                        foundAny = true
                    }

                    val subs = json.optJSONArray("subtitles")
                    if (subs != null) {
                        for (i in 0 until subs.length()) {
                            val subObj = subs.optJSONObject(i) ?: continue
                            val subUrl = subObj.optString("url", "").trim()
                            if (subUrl.isBlank()) continue
                            val subLang = subObj.optString("subtitleLanguage", langParam)
                            val subProxyUrl =
                                "$mainUrl/index.php?action=proxy_sub&id=$id&ep=$ep&sv=$sv&lang=$langParam&sub=$i"
                            subtitleCallback.invoke(newSubtitleFile(subLang, subProxyUrl))
                        }
                    }

                    if (foundAny && sv == 1) break
                } catch (_: Exception) {
                }
            }
        }

        return foundAny
    }

    private fun parseQuality(label: String): Int {
        return when {
            label.contains("1080", true) -> Qualities.P1080.value
            label.contains("720", true) -> Qualities.P720.value
            label.contains("540", true) -> Qualities.P480.value
            label.contains("480", true) -> Qualities.P480.value
            label.contains("360", true) -> Qualities.P360.value
            else -> Qualities.Unknown.value
        }
    }
}
