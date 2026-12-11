package com.example.engine

import java.util.LinkedHashMap

object GamingDictionary {

    // High-performance LRU Cache for instantaneous repeated subtitle/HUD lookups
    private val lruCache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > 600
        }
    }

    val GAMING_TERMS: Map<String, String> = mapOf(
        "main quest" to "مأموریت اصلی",
        "side quest" to "مأموریت فرعی",
        "mission accomplished" to "مأموریت با موفقیت انجام شد",
        "mission failed" to "شکست در مأموریت",
        "defeat all enemies" to "تمامی دشمنان را نابود کنید",
        "press to skip" to "برای رد کردن فشار دهید",
        "fast travel" to "سفر سریع",
        "skill tree" to "درخت مهارت‌ها",
        "critical hit" to "ضربه مهلک و کاری",
        "continue" to "ادامه بازی",
        "new game" to "بازی جدید",
        "load game" to "بارگذاری ذخیره",
        "save game" to "ذخیره بازی",
        "game over" to "پایان بازی",
        "you died" to "شما کشته شدید",
        "talk to" to "صحبت با",
        "quest" to "مأموریت",
        "objective" to "هدف مأموریت",
        "objectives" to "اهداف مأموریت",
        "checkpoint" to "نقطه ذخیره (چک‌پوینت)",
        "boss" to "غول آخر (باس)",
        "respawn" to "ظهور مجدد",
        "loot" to "غنائم و آیتم‌ها",
        "crafting" to "ساخت و ارتقا",
        "inventory" to "کوله‌پشتی و تجهیزات",
        "heal" to "بازیابی سلامت",
        "health" to "میزان سلامت",
        "mana" to "مانا (انرژی جادویی)",
        "stamina" to "استقامت",
        "perk" to "مهارت ویژه",
        "perks" to "مهارت‌های ویژه",
        "headshot" to "شلیک به سر (هدشات)",
        "stealth" to "مخفی‌کاری",
        "difficulty" to "درجه سختی",
        "skip" to "رد کردن",
        "settings" to "تنظیمات",
        "controls" to "کنترل‌ها",
        "equip" to "تجهیز کردن",
        "unequip" to "برداشتن تجهیز",
        "upgrade" to "ارتقا دادن",
        "potion" to "معجون سلامت",
        "damage" to "میزان آسیب",
        "armor" to "زره دفاعی",
        "shield" to "سپر محافظ",
        "weapon" to "سلاح",
        "low ammo" to "کمبود مهمات",
        "ammo" to "مهمات",
        "ammunition" to "مهمات",
        "defeat" to "شکست دادن",
        "investigate" to "بررسی و تحقیق کنید",
        "follow" to "دنبال کردن",
        "escape" to "فرار کنید",
        "survive" to "زنده بمانید",
        "reload" to "خشاب‌گذاری",
        "interact" to "تعامل",
        "hold" to "نگه دارید",
        "press" to "فشار دهید",
        "warning" to "هشدار",
        "search" to "جستجو",
        "map" to "نقشه",
        "locked" to "قفل است",
        "unlocked" to "باز شد",
        "mission" to "مأموریت",
        "waypoint" to "نقطه مسیر",
        "wanted" to "تحت تعقیب",
        "eliminated" to "حذف شد",
        "victory" to "پیروزی",
        "paused" to "توقف موقت"
    )

    private val sortedTermEntries: List<Pair<Regex, String>> by lazy {
        GAMING_TERMS.entries
            .sortedByDescending { it.key.length }
            .map { (en, fa) -> Regex("(?i)\\b${Regex.escape(en)}\\b") to fa }
    }

    val COMMON_DIALOGUE_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("(?i)\\bwhere are we going\\b") to "کجا داریم میریم؟",
        Regex("(?i)\\bwhat is happening\\b") to "چه اتفاقی داره می‌افته؟",
        Regex("(?i)\\bwhat's going on\\b") to "اینجا چه خبره؟",
        Regex("(?i)\\bwe need to get out of here\\b") to "باید هر چه سریع‌تر از اینجا خارج بشیم!",
        Regex("(?i)\\bwatch your back\\b") to "مواظب پشت سرت باش!",
        Regex("(?i)\\bthey are coming\\b") to "دارن میان!",
        Regex("(?i)\\bfollow me\\b") to "دنبال من بیا!",
        Regex("(?i)\\bi will handle this\\b") to "خودم این رو حل می‌کنم.",
        Regex("(?i)\\btake cover\\b") to "سنگر بگیر!",
        Regex("(?i)\\bwe don't have much time\\b") to "وقت زیادی نداریم!",
        Regex("(?i)\\bstay alert\\b") to "هوشیار بمون!",
        Regex("(?i)\\btrust me\\b") to "به من اعتماد کن.",
        Regex("(?i)\\bget ready\\b") to "آماده شو!",
        Regex("(?i)\\bi found something\\b") to "یه چیزی پیدا کردم!",
        Regex("(?i)\\bopen the door\\b") to "در رو باز کن!",
        Regex("(?i)\\bhold on\\b") to "طاقت بیار! صبر کن.",
        Regex("(?i)\\bkeep moving\\b") to "به حرکت ادامه بده!",
        Regex("(?i)\\bdon't shoot\\b") to "شلیک نکن!",
        Regex("(?i)\\bneed backup\\b") to "نیروی کمکی می‌خوایم!",
        Regex("(?i)\\bmission complete\\b") to "مأموریت کامل شد!",
        Regex("(?i)^press\\s+(?:any\\s+(?:key|button)|[a-z0-9]{1,3})\\s+to\\s+continue$") to "برای ادامه دکمه را فشار دهید",
        Regex("(?i)^press\\s+(?:any\\s+(?:key|button)|[a-z0-9]{1,3})\\s+to\\s+interact$") to "برای تعامل دکمه را فشار دهید",
        Regex("(?i)^press\\s+(?:any\\s+(?:key|button)|[a-z0-9]{1,3})\\s+to\\s+skip$") to "برای رد کردن دکمه را فشار دهید",
        Regex("(?i)^press\\s+(?:any\\s+(?:key|button)|[a-z0-9]{1,3})\\s+to\\s+reload$") to "برای خشاب‌گذاری دکمه را فشار دهید"
    )

    fun translateOffline(englishText: String): String {
        return translateOfflineWithMatchInfo(englishText).first
    }

    /**
     * Returns (translatedText, matchedAnyTermOrPattern) so SMART_AUTO only uses offline
     * dictionary results when a full pure-Persian translation is produced (never half-English soup).
     */
    fun translateOfflineWithMatchInfo(englishText: String): Pair<String, Boolean> {
        val trimmed = englishText.trim()
        if (trimmed.isEmpty()) return "" to false

        synchronized(lruCache) {
            lruCache[trimmed]?.let { cached ->
                return cached to (cached != "«$trimmed»")
            }
        }

        val lower = trimmed.lowercase()

        for ((regex, fa) in COMMON_DIALOGUE_PATTERNS) {
            if (regex.containsMatchIn(lower)) {
                cacheResult(trimmed, fa)
                return fa to true
            }
        }

        GAMING_TERMS[lower]?.let { exact ->
            cacheResult(trimmed, exact)
            return exact to true
        }

        var translated = trimmed
        for ((regex, fa) in sortedTermEntries) {
            if (regex.containsMatchIn(translated)) {
                translated = regex.replace(translated, fa)
            }
        }

        val hasLeftoverLatin = translated.any { it in 'A'..'Z' || it in 'a'..'z' }
        val hasPersian = translated.any { it in '\u0600'..'\u06FF' }
        if (translated != trimmed && hasPersian && !hasLeftoverLatin) {
            cacheResult(trimmed, translated)
            return translated to true
        }

        val heuristic = smartTranslateSentence(trimmed)
        cacheResult(trimmed, heuristic)
        return heuristic to (heuristic != "«$trimmed»")
    }

    private fun cacheResult(key: String, value: String) {
        synchronized(lruCache) {
            lruCache[key] = value
        }
    }

    private fun smartTranslateSentence(text: String): String {
        val lower = text.lowercase()
        return when {
            lower.contains("find") && lower.contains("key") -> "کلید را پیدا کنید"
            lower.contains("talk to") -> "با شخصیت مشخص‌شده صحبت کنید"
            lower.contains("eliminate") || lower.contains("kill") -> "هدف را از بین ببرید"
            lower.contains("defend") -> "از این موقعیت دفاع کنید"
            lower.contains("reach") -> "به مقصد مورد نظر برسید"
            lower.contains("collect") -> "آیتم‌های مورد نیاز را جمع‌آوری کنید"
            lower.contains("unlock") -> "قفل را باز کنید"
            lower.contains("press") && (lower.contains("button") || lower.contains("continue")) -> "دکمه را فشار دهید"
            lower.contains("look at") -> "به آنجا نگاه کنید"
            lower.contains("danger") -> "خطر در نزدیکی شماست"
            else -> "«$text»"
        }
    }
}
