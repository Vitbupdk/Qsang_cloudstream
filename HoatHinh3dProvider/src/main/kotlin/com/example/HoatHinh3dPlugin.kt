package com.example

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class HoatHinh3dPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(HoatHinh3dProvider())
    }
}
