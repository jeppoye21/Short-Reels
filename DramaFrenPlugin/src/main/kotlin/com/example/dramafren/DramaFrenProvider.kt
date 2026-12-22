package com.example.dramafren

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.json.JSONObject
import org.jsoup.nodes.Element
import java.net.URLEncoder

class DramaFrenProvider : MainAPI() {
    override var mainUrl = "https://dramaboxv2.dramafren.org"
    override var name = "DramaFren (DramaBox)"
    override val hasMainPage = true
    override var lang = "en"
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.AsianDrama, TvType.TvSeries)

    // Opsyonal: lagyan mo ng browser User-Agent at cf_clearance cookie kung 403/blangko pa rin
    private val cfHeaders: Map<String, String> = mapOf(
        "Referer" to "$mainUrl/"
        // "User-Agent" to "PASTE_YOUR_BROWSER_USER_AGENT_HERE",
        // "Cookie" to "cf_clearance=PASTE_YOUR_CF_CLEARANCE_HERE"
    )

    override val mainPage = mainPageOf(
        "$mainUrl/index.php?page=home&p_hist=" to "Recently Watched"
    )

    private fun Element.toSearchResult(): SearchResponse? {
        val href = this.attr("href")
        if (href.isBlank()) return null
        val fullUrl = fixUrl(href)
        val title = this.selectFirst("h3")?.text()?.trim() ?: return null
        val posterUrl = this.selectFirst("img")?.attr("src")

        return newTvSeriesSearchResponse(title, fullUrl, TvType.AsianDrama) {
            this.posterUrl = posterUrl
        }
    }

    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest
    ): HomePageResponse {
        val url = "${request.data}$page"
        val doc = app.get(url, headers = cfHeaders).document
        val home = doc.select("div.grid a[href*='page=detail']").mapNotNull {
            it.toSearchResult()
        }
        return newHomePageResponse(
            list = HomePageList(
                name = request.name,
                list = home,
                isHorizontalImages = false
            ),
            hasNext = home.isNotEmpty()
        )
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val url = "$mainUrl/index.php?page=search_result&q=$encodedQuery&lang=en"
        val doc = app.get(url, headers = cfHeaders).document
        return doc.select("div.grid a[href*='page=detail']").mapNotNull {
            it.toSearchResult()
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val id = Regex("[?&]id=([0-9]+)").find(url)?.groupValues?.get(1) ?: return null
        val slug = Regex("[?&]slug=([^&]+)").find(url)?.groupValues?.get(1) ?: "drama"
        val dramaLang = Regex("[?&]lang=([^&]+)").find(url)?.groupValues?.get(1) ?: "en"

        val watchUrl = "$mainUrl/index.php?page=watch&id=$id&ep=1&lang=$dramaLang&slug=$slug&sv=1"
        val doc = app.get(watchUrl, headers = cfHeaders).document

        val title = doc.selectFirst("div.tk-overlay-bottom h2")?.text()?.trim()
            ?: doc.selectFirst("meta[property='og:title']")?.attr("content")?.substringBefore(" - Full Episodes")
            ?: "Unknown Drama"

        val poster = doc.selectFirst("video#player")?.attr("poster")?.substringBefore("?")
            ?: doc.selectFirst("meta[property='og:image']")?.attr("content")

        val plot = doc.selectFirst("meta[name='description']")?.attr("content")

        val episodes = doc.select("div#sheet-episodes a").mapNotNull { epEl ->
            val epHref = epEl.attr("href")
            val epNum = Regex("[?&]ep=([0-9]+)").find(epHref)?.groupValues?.get(1)?.toIntOrNull()
                ?: epEl.text().trim().toIntOrNull()
                ?: return@mapNotNull null

            val epData = "$id|$epNum|$dramaLang"
            newEpisode(epData) {
                this.name = "Episode $epNum"
                this.episode = epNum
            }
        }

        val finalEpisodes = episodes.ifEmpty {
            listOf(
                newEpisode("$id|1|$dramaLang") {
                    this.name = "Episode 1"
                    this.episode = 1
                }
            )
        }

        return newTvSeriesLoadResponse(title, url, TvType.AsianDrama, finalEpisodes) {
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
        val parts = data.split("|")
        if (parts.size < 3) return false
        val id = parts[0]
        val ep = parts[1]
        val dramaLang = parts[2]

        var foundAny = false

        for (sv in 1..3) {
            val apiUrl = "$mainUrl/index.php?action=get_video&id=$id&ep=$ep&lang=$dramaLang&sv=$sv"
            try {
                val requestHeaders = cfHeaders + mapOf(
                    "Accept" to "application/json",
                    "Referer" to "$mainUrl/index.php?page=watch&id=$id&ep=$ep&lang=$dramaLang&sv=$sv"
                )
                val body = app.get(apiUrl, headers = requestHeaders).text

                val json = JSONObject(body)
                if (!json.optBoolean("ok", false)) continue
                val videoUrl = json.optString("videoUrl", "").trim()
                if (videoUrl.isBlank()) continue

                val isHls = json.optBoolean("isHls", false)

                if (!foundAny) {
                    val subs = json.optJSONArray("subtitles")
                    if (subs != null) {
                        for (i in 0 until subs.length()) {
                            val subObj = subs.optJSONObject(i) ?: continue
                            val subUrl = subObj.optString("url", "").trim()
                            if (subUrl.isBlank()) continue
                            val subCode = subObj.optString("subtitleLanguage", dramaLang)
                            val subProxyUrl = "$mainUrl/index.php?action=proxy_sub&id=$id&ep=$ep&sv=$sv&lang=$dramaLang&sub=$i"
                            subtitleCallback.invoke(
                                SubtitleFile(
                                    lang = getLanguageLabel(subCode),
                                    url = subProxyUrl
                                )
                            )
                        }
                    }
                }

                val mainIsM3u8 = isHls || videoUrl.contains(".m3u8", ignoreCase = true)
                callback.invoke(
                    newExtractorLink(
                        source = name,
                        name = "Server $sv (Auto)",
                        url = videoUrl,
                        type = if (mainIsM3u8) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
                    ) {
                        this.referer = "$mainUrl/"
                        this.quality = Qualities.Unknown.value
                    }
                )
                foundAny = true

                val qualities = json.optJSONArray("qualities")
                if (qualities != null) {
                    for (i in 0 until qualities.length()) {
                        val qObj = qualities.optJSONObject(i) ?: continue
                        val qUrl = qObj.optString("url", "").trim()
                        if (qUrl.isBlank() || qUrl == videoUrl) continue
                        val qLabel = qObj.optString("quality", "HD")
                        val qIsM3u8 = qUrl.contains(".m3u8", ignoreCase = true)
                        callback.invoke(
                            newExtractorLink(
                                source = name,
                                name = "Server $sv ($qLabel)",
                                url = qUrl,
                                type = if (qIsM3u8) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
                            ) {
                                this.referer = "$mainUrl/"
                                this.quality = getQualityFromName(qLabel)
                            }
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        return foundAny
    }

    private fun getLanguageLabel(code: String): String {
        return when (code) {
            "en" -> "English"
            "id", "in" -> "Indonesian"
            "zhHans" -> "Chinese (Simplified)"
            "zh" -> "Chinese (Traditional)"
            "es" -> "Spanish"
            "de" -> "German"
            "fr" -> "French"
            "pt" -> "Portuguese"
            "ko" -> "Korean"
            "th" -> "Thai"
            "vi" -> "Vietnamese"
            "ar" -> "Arabic"
            "ja" -> "Japanese"
            "it" -> "Italian"
            else -> code.uppercase()
        }
    }
}
