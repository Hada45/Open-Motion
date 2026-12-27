package android.provider

@kotlin.native.ObjCName("DroidSettings") object Settings {
    const val ACTION_APPLICATION_DETAILS_SETTINGS = "android.settings.APPLICATION_DETAILS_SETTINGS"
    object Global {
        const val ANIMATOR_DURATION_SCALE = "animator_duration_scale"
        @JvmStatic fun getFloat(resolver: android.content.ContentResolver?, name: String, fallback: Float): Float = fallback
        @JvmStatic fun getFloat(resolver: android.content.ContentResolver?, name: String): Float = 1f
        @JvmStatic fun getUriFor(name: String): android.net.Uri = android.net.Uri.parse("content://settings/global/$name")
    }
}
