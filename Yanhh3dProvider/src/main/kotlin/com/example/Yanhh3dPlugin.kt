package com.example

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class Yanhh3dPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(Yanhh3dProvider())
    }
}
