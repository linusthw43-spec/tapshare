package de.tapshare

import android.app.Application
import de.tapshare.nearby.NearbyEngine

class TapShareApp : Application() {

    /** Single engine instance shared by [MainActivity] and the HCE service. */
    lateinit var engine: NearbyEngine
        private set

    override fun onCreate() {
        super.onCreate()
        engine = NearbyEngine(this)
    }
}
