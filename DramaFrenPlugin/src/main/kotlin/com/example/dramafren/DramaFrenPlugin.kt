package com.example.dramafren

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class DramaFrenPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(DramaFrenProvider())
    }
}
