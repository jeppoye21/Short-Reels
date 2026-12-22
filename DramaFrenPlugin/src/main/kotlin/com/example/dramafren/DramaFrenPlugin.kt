package com.example.dramafren

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class DramaFrenPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(DramaFrenProvider())
    }
}
