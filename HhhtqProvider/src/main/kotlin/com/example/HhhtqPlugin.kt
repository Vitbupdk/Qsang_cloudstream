package com.example

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class HhhtqPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(HhhtqProvider())
    }
}
