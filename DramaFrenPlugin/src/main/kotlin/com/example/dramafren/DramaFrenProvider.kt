package com.lagradost.cloudstream3.plugins

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.utils.*
import org.jsoup.nodes.Element
import java.net.URLEncoder

class DramaFrenProvider : MainAPI() {
    override var mainUrl = "https://dramaboxv2.dramafren.org"
    override var name = "DramaFren (DramaBox)"
    override val hasMainPage = true
    override var lang = "en"
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.AsianDrama, TvType.TvSeries)

    private val cfKiller = CloudflareKiller()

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
        val doc = app.get(url, interceptor = cfKiller).document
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
        val doc = app.get(url, interceptor = cfKiller).document
        return doc.select("div.grid a[href*='page=detail']").mapNotNull {
            it.toSearchResult()
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val id = Regex("[?&]id=([0-9]+)").find(url)?.groupValues?.get(1) ?: return null
        val slug = Regex("[?&]slug=([^&]+)").find(url)?.groupValues?.get(1) ?: "drama"
        val dramaLang = Regex("[?&]lang=([^&]+)").find(url)?.groupValues?.get(1) ?: "en"

        // Gamitin natin ang watch page ng Ep 1 para makuha ang title, poster, plot, at buong episode grid
        val watchUrl = "$mainUrl/index.php?page=watch&id=$id&ep=1&lang=$dramaLang&slug=$slug&sv=1"
        val doc = app.get(watchUrl, interceptor = cfKiller).document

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

        // Fallback kung sakaling 1 episode lang o hindi nag-render ang sheet-episodes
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

        // I-check ang Server 1, 2, at 3
        for (sv in 1..3) {
            val apiUrl = "$mainUrl/index.php?action=get_video&id=$id&ep=$ep&lang=$dramaLang&sv=$sv"
            try {
                val res = app.get(
                    apiUrl,
                    headers = mapOf(
                        "Accept" to "application/json",
                        "Referer" to "$mainUrl/index.php?page=watch&id=$id&ep=$ep&lang=$dramaLang&sv=$sv"
                    ),
                    interceptor = cfKiller
                ).parsedSafe<GetVideoResponse>() ?: continue

                if (res.ok != true || res.videoUrl.isNullOrBlank()) continue

                // 1. I-load ang mga subtitles (isang beses lang para hindi mag-duplicate sa player)
                if (!foundAny && !res.subtitles.isNullOrEmpty()) {
                    res.subtitles.forEachIndexed { index, sub ->
                        if (!sub.url.isNullOrBlank()) {
                            val subCode = sub.subtitleLanguage ?: dramaLang
                            // Gamitin ang proxy_sub ng site para walang CORS/403 issues
                            val subProxyUrl = "$mainUrl/index.php?action=proxy_sub&id=$id&ep=$ep&sv=$sv&lang=$dramaLang&sub=$index"
                            subtitleCallback.invoke(
                                SubtitleFile(
                                    lang = getLanguageLabel(subCode),
                                    url = subProxyUrl
                                )
                            )
                        }
                    }
                }

                // 2. I-load ang main videoUrl
                val mainIsM3u8 = res.isHls == true || res.videoUrl.contains(".m3u8", ignoreCase = true)
                callback.invoke(
                    newExtractorLink(
                        source = name,
                        name = "Server $sv (Auto)",
                        url = res.videoUrl,
                        type = if (mainIsM3u8) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
                    ) {
                        this.referer = "$mainUrl/"
                        this.quality = Qualities.Unknown.value
                    }
                )
                foundAny = true

                // 3. I-load ang iba pang qualities (720p, 1080p, etc.) kung meron
                res.qualities?.forEach { q ->
                    if (!q.url.isNullOrBlank() && q.url != res.videoUrl) {
                        val qIsM3u8 = q.url.contains(".m3u8", ignoreCase = true)
                        callback.invoke(
                            newExtractorLink(
                                source = name,
                                name = "Server $sv (${q.quality ?: "HD"})",
                                url = q.url,
                                type = if (qIsM3u8) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
                            ) {
                                this.referer = "$mainUrl/"
                                this.quality = getQualityFromName(q.quality)
                            }
                        )
                    }
                }
            } catch (_: Exception) {
                // Skip kapag down ang isang server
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

    data class GetVideoResponse(
        @JsonProperty("ok") val ok: Boolean? = null,
        @JsonProperty("videoUrl") val videoUrl: String? = null,
        @JsonProperty("isHls") val isHls: Boolean? = null,
        @JsonProperty("qualities") val qualities: List<VideoQuality>? = null,
        @JsonProperty("subtitles") val subtitles: List<VideoSubtitle>? = null
    )

    data class VideoQuality(
        @JsonProperty("quality") val quality: String? = null,
        @JsonProperty("url") val url: String? = null
    )

    data class VideoSubtitle(
        @JsonProperty("url") val url: String? = null,
        @JsonProperty("subtitleLanguage") val subtitleLanguage: String? = null
    )
}
