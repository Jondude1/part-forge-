package com.jondude.partforge

import android.app.Application
import com.jondude.partforge.core.Prefs

class PartForgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
    }
}
