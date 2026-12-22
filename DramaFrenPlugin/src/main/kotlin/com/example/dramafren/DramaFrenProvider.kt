package com.example.dramafren

import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.fixUrlNull
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink

class DramaFrenProvider : MainAPI() {
    override var mainUrl = "https://example.com"
    override var name = "DramaFren (DramaBox)"
    override val hasMainPage = true
    override var lang = "en"
    override val supportedTypes = setOf(TvType.AsianDrama, TvType.TvSeries)

    override val mainPage = mainPageOf(
        "$mainUrl/trending" to "Trending",
        "$mainUrl/latest" to "Latest"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = app.get(request.data).document
        val items = ArrayList<SearchResponse>()
        for (el in doc.select("a")) {
            val title = el.attr("title").ifBlank { el.text().trim() }
            val href = fixUrlNull(el.attr("href"))
            if (title.isBlank() || href.isNullOrBlank()) continue

            val poster = el.selectFirst("img")?.let { img ->
                fixUrlNull(img.attr("data-src").ifBlank { img.attr("src") })
            }

            val entry = newTvSeriesLoadResponse(title, href, TvType.AsianDrama, emptyList()) {
                posterUrl = poster
            } as SearchResponse
            items.add(entry)
        }
        return newHomePageResponse(request.name, items)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val doc = app.get("$mainUrl/search?q=$query").document
        val items = ArrayList<SearchResponse>()
        for (el in doc.select("a")) {
            val title = el.attr("title").ifBlank { el.text().trim() }
            val href = fixUrlNull(el.attr("href"))
            if (title.isBlank() || href.isNullOrBlank()) continue

            val poster = el.selectFirst("img")?.let { img ->
                fixUrlNull(img.attr("data-src").ifBlank { img.attr("src") })
            }

            val entry = newTvSeriesLoadResponse(title, href, TvType.AsianDrama, emptyList()) {
                posterUrl = poster
            } as SearchResponse
            items.add(entry)
        }
        return items
    }

    override suspend fun load(url: String): LoadResponse {
        val doc = app.get(url).document
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty().ifBlank { name }
        val poster = doc.selectFirst("img")?.let { img ->
            fixUrlNull(img.attr("data-src").ifBlank { img.attr("src") })
        }
        val plot = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()

        return newTvSeriesLoadResponse(title, url, TvType.AsianDrama, emptyList()) {
            posterUrl = poster
            this.plot = plot
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        callback.invoke(
            newExtractorLink(
                source = this.name,
                name = this.name,
                url = data
            ) {
                referer = mainUrl
                quality = Qualities.Unknown.value
            }
        )
        return true
    }
}
