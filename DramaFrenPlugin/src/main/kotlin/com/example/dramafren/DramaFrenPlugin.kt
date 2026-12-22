package com.example.dramafren

import android.content.Context
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class DramaFrenPlugin : BasePlugin() {
    override fun load(context: Context) {
        registerMainAPI(DramaFrenProvider())
    }
}
