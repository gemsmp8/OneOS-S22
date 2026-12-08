package com.fahadali.oneos.ui

class OneOsApplication : android.app.Application() {
    init {
        // Tester builds (-Poneos.a17OnA16=true) only. Here, in the constructor, because the findings provider is
        // created before onCreate and Profiles.BUILT_IN is built from the flag the first time anything reads it.
        com.fahadali.oneos.core.model.Experimental.hostSdk = android.os.Build.VERSION.SDK_INT
        com.fahadali.oneos.core.model.Experimental.a17OnA16 = com.fahadali.oneos.BuildConfig.A17_ON_A16
        com.fahadali.oneos.core.model.Experimental.colorOsOnA16 = com.fahadali.oneos.BuildConfig.COLOROS_ON_A16
        com.fahadali.oneos.core.model.Experimental.aospOnA16 = com.fahadali.oneos.BuildConfig.AOSP_ON_A16
        com.fahadali.oneos.core.model.Experimental.hyperOsS22 = com.fahadali.oneos.BuildConfig.HYPEROS_S22
        // BuildConfig.APPLICATION_ID is the installed package name (including the HyperOS suffix); the
        // activity namespace remains com.fahadali.oneos.ui in both editions.
        com.fahadali.oneos.core.model.Experimental.applicationId = com.fahadali.oneos.BuildConfig.APPLICATION_ID
        com.fahadali.oneos.core.model.Experimental.splashActivityClass = GapSplashActivity::class.java.name
    }

    override fun onCreate() {
        super.onCreate()
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
    }
}
