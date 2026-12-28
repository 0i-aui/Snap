package com.snap.downloader.i18n

/**
 * Every visible label lives here so the two shipped languages stay in step.
 * Arabic is the first RTL language; the layout direction follows [isArabic].
 */
class Strings(val code: String) {

    val isArabic: Boolean get() = code == "ar"

    private fun t(english: String, arabic: String): String = if (isArabic) arabic else english

    val appName: String get() = t("Snap", "سناب")
    val tagline: String get() = t("Grab it. Keep it.", "نزّله. خليه معاك.")
    val home: String get() = t("Home", "الرئيسية")
    val downloads: String get() = t("Downloads", "التحميلات")
    val library: String get() = t("Library", "المكتبة")
    val settings: String get() = t("Settings", "الإعدادات")

    val linkHint: String get() = t("Paste a video link", "الصق رابط فيديو")
    val fetch: String get() = t("Fetch", "جيب")
    val browse: String get() = t("Browse", "اتصفح")
    val trending: String get() = t("Trending", "الأكثر رواجًا")
    val trendingUnavailable: String get() = t("Trending is unavailable right now.", "الترند مش متاح دلوقتي.")
    val paste: String get() = t("Paste", "لصق")
    val clear: String get() = t("Clear", "مسح")
    val shortcuts: String get() = t("Supported sites", "مواقع مدعومة")
    val recent: String get() = t("Recent", "الأخيرة")
    val nothingRecent: String get() = t("Nothing downloaded yet.", "لسه مفيش حاجة اتحملت.")

    val engineStarting: String get() = t("Preparing downloader…", "بجهّز المحمّل…")
    val engineReady: String get() = t("Downloader ready", "المحمّل جاهز")
    val engineFailed: String get() = t("Downloader failed to start", "المحمّل مشتغلش")

    val readingLink: String get() = t("Reading the link…", "بقرأ الرابط…")
    val pickQuality: String get() = t("Pick a quality", "اختار الجودة")
    val bestAvailable: String get() = t("Best available", "أعلى جودة متاحة")
    val audioOnly: String get() = t("Audio only (M4A)", "صوت بس (M4A)")
    val sizeUnknown: String get() = t("size unknown", "الحجم مش معروف")
    val download: String get() = t("Download", "تحميل")
    val cancel: String get() = t("Cancel", "إلغاء")

    val queued: String get() = t("Queued", "في الطابور")
    val running: String get() = t("Downloading", "بيتحمّل")
    val paused: String get() = t("Paused", "متوقف")
    val done: String get() = t("Done", "خلص")
    val failed: String get() = t("Failed", "فشل")
    val canceled: String get() = t("Canceled", "اتلغى")

    val pause: String get() = t("Pause", "إيقاف")
    val resume: String get() = t("Resume", "كمّل")
    val remove: String get() = t("Remove", "شيل")
    val open: String get() = t("Open", "افتح")
    val share: String get() = t("Share", "شير")
    val delete: String get() = t("Delete", "امسح")
    val emptyDownloads: String get() = t("No downloads yet. Paste a link on Home.", "مفيش تحميلات. الصق رابط من الرئيسية.")
    val emptyLibrary: String get() = t("Downloaded files show up here.", "الملفات اللي تتحمل هتظهر هنا.")
    val refresh: String get() = t("Refresh", "تحديث")

    val language: String get() = t("Language", "اللغة")
    val english: String get() = t("English", "English")
    val arabic: String get() = t("Arabic", "العربية")
    val theme: String get() = t("Theme", "الثيم")
    val dark: String get() = t("Dark", "غامق")
    val light: String get() = t("Light", "فاتح")
    val systemTheme: String get() = t("Follow system", "حسب النظام")
    val storage: String get() = t("Saved to", "بيتحفظ في")
    val engineVersion: String get() = t("yt-dlp version", "إصدار yt-dlp")
    val coreEngine: String get() = t("Rust core", "نواة Rust")
    val abis: String get() = t("Build targets", "الأجهزة المدعومة")

    val deleteConfirm: String get() = t("Delete this file?", "تمسح الملف ده؟")
    val yes: String get() = t("Yes", "أيوه")
    val no: String get() = t("No", "لأ")
    val unreadableLink: String get() = t("That link could not be read.", "الرابط ده مقروءش.")
    val sharedNothing: String get() = t("Nothing to download in that share.", "مفيش حاجة تتحمل في المشاركة دي.")

    fun stateLabel(state: String): String = when (state) {
        "QUEUED" -> queued
        "RUNNING" -> running
        "PAUSED" -> paused
        "DONE" -> done
        "FAILED" -> failed
        "CANCELED" -> canceled
        else -> state
    }
}
