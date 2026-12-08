package com.ombhrum.fabushi

import android.app.Application

/**
 * Clean Android Application entrypoint for Fabushi v3.0.0.
 * Zero MikaApp inheritance — all client/sync/bot/workflow logic lives in the unified Rust kernel
 * and headless device control lives in `:phone-control`.
 */
class FabushiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        @Volatile
        lateinit var instance: FabushiApplication
            private set
    }
}
