package com.example.engine

import com.example.model.GameZoneProfile
import com.example.model.PackTranslationPolicy
import com.example.model.TvGroupLayoutSpec
import com.example.model.ZoneConfig
import com.example.model.ZoneGroup

/**
 * GlossaSub-inspired Game Intelligence Profile:
 * Provides tailored OCR zones, TV layouts, speaker color palette, game lore glossary,
 * and built-in starter pack metadata for every major supported franchise.
 */
data class BuiltInGameCatalogEntry(
    val packId: String,
    val profileId: String,
    val title: String,
    val titleFa: String,
    val seriesFa: String,
    val assetDir: String,
    val descriptionFa: String,
    val aiToneDirective: String,
    val gameGlossary: Map<String, String>,
    val speakerColors: Map<String, Long>,
    val phoneZones: List<ZoneConfig>,
    val tvLayouts: List<TvGroupLayoutSpec>
) {
    fun toGameZoneProfile(cueCount: Int = 0, sectionsSummary: String = "دیالوگ • راهنما • نامه‌ها/گوشی • منو"): GameZoneProfile =
        GameZoneProfile(
            id = profileId,
            name = title,
            subtitleFa = "$titleFa • $sectionsSummary",
            isBuiltIn = true,
            phoneZones = phoneZones,
            tvLayouts = tvLayouts,
            linkedPackId = packId,
            packFolderName = "game_subtitle_packs/$packId",
            packCueCount = cueCount,
            packSectionsSummary = sectionsSummary,
            packTranslationPolicy = PackTranslationPolicy.PACK_FIRST_THEN_LIVE
        )
}

object GameLibraryCatalog {

    const val PACK_GTA_V = GameSubtitlePackRepository.DEFAULT_GTA_V_PACK_ID
    const val PACK_GTA_IV = "gta_iv_farsi"
    const val PACK_RDR2 = "rdr2_farsi"
    const val PACK_TOMB_RAIDER_2013 = "tomb_raider_2013"
    const val PACK_RISE_TOMB_RAIDER = "rise_tomb_raider"
    const val PACK_SHADOW_TOMB_RAIDER = "shadow_tomb_raider"
    const val PACK_RE7_BIOHAZARD = "re7_biohazard"
    const val PACK_RE8_VILLAGE = "re8_village"

    val ALL_GAMES: List<BuiltInGameCatalogEntry> = listOf(
        BuiltInGameCatalogEntry(
            packId = PACK_GTA_V,
            profileId = GameZoneProfile.ID_GTA_V,
            title = "GTA V",
            titleFa = "جی‌تی‌ای ۵ (لوس سانتوس)",
            seriesFa = "سری GTA",
            assetDir = "default_packs/gta_v",
            descriptionFa = "دیالوگ‌های مایکل/فرانکلین/ترور، راهنمای نقشه و کنترل، گوشی موبایل و منوهای بازی",
            aiToneDirective = "Modern Los Santos crime drama slang — sharp, punchy, streetwise Iranian colloquial Persian matching GTA V's dark comedy.",
            gameGlossary = mapOf(
                "Michael" to "مایکل", "Trevor" to "ترور", "Franklin" to "فرانکلین",
                "Lester" to "لستر", "Lamar" to "لامار", "Amanda" to "آماندا",
                "Jimmy" to "جیمی", "Tracey" to "تریسی", "Chop" to "چاپ",
                "Los Santos" to "لوس سانتوس", "Blaine County" to "بلین کانتی",
                "FIB" to "اف‌آی‌بی", "Heist" to "سرقت بزرگ", "Wasted" to "کشته شدی",
                "Busted" to "دستگیر شدی", "Wanted Level" to "سطح تعقیب پلیس",
                "Weapon Wheel" to "منوی سلاح", "Special Ability" to "قدرت ویژه"
            ),
            speakerColors = mapOf(
                "مایکل" to 0xFF38BDF8, "Michael" to 0xFF38BDF8,
                "فرانکلین" to 0xFF22C55E, "Franklin" to 0xFF22C55E,
                "ترور" to 0xFFFF6D00, "Trevor" to 0xFFFF6D00,
                "لستر" to 0xFFC084FC, "Lester" to 0xFFC084FC,
                "لامار" to 0xFFFACC15, "Lamar" to 0xFFFACC15,
                "آماندا" to 0xFFF472B6, "Amanda" to 0xFFF472B6
            ),
            phoneZones = listOf(
                ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.10f, 0.78f, 0.80f, 0.16f),
                ZoneConfig(2, ZoneGroup.GUIDE, true, 0.02f, 0.03f, 0.34f, 0.22f, ttsEnabled = false),
                ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.72f, 0.45f, 0.26f, 0.44f, ttsEnabled = false),
                ZoneConfig(4, ZoneGroup.FREE, false, 0.64f, 0.04f, 0.34f, 0.18f)
            ),
            tvLayouts = listOf(
                TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.12f, 0.82f, 0.76f, 0.14f, 30f),
                TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.02f, 0.03f, 0.34f, 0.19f, 20f),
                TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.74f, 0.46f, 0.23f, 0.42f, 19f),
                TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.66f, 0.04f, 0.31f, 0.16f, 20f)
            )
        ),
        BuiltInGameCatalogEntry(
            packId = PACK_GTA_IV,
            profileId = "GTA_IV",
            title = "GTA IV",
            titleFa = "جی‌تی‌ای ۴ (لیبرتی سیتی)",
            seriesFa = "سری GTA",
            assetDir = "default_packs/gta_iv",
            descriptionFa = "دیالوگ‌های نیکو و رومن بلیک، پیامک‌های موبایل، راهنما و منوهای لیبرتی سیتی",
            aiToneDirective = "Gritty, cynical Liberty City immigrant crime drama — grounded, tough, natural spoken Iranian Persian.",
            gameGlossary = mapOf(
                "Niko" to "نیکو", "Roman" to "رومن", "Brucie" to "بروسی",
                "Little Jacob" to "لیتل جیکوب", "Dimitri" to "دیمیتری", "Vlad" to "ولاد",
                "Michelle" to "میشل", "Packie" to "پکی", "Kate" to "کیت",
                "Liberty City" to "لیبرتی سیتی", "Broker" to "بروکر", "Algonquin" to "الگونکوئین",
                "Bowling" to "بولینگ", "Safehouse" to "خانه امن", "Pay 'n' Spray" to "تعمیرگاه رنگ و صافکاری"
            ),
            speakerColors = mapOf(
                "نیکو" to 0xFF38BDF8, "Niko" to 0xFF38BDF8,
                "رومن" to 0xFFFACC15, "Roman" to 0xFFFACC15,
                "بروسی" to 0xFFFF6D00, "Brucie" to 0xFFFF6D00,
                "دیمیتری" to 0xFFEF4444, "Dimitri" to 0xFFEF4444,
                "لیتل جیکوب" to 0xFF22C55E, "Little Jacob" to 0xFF22C55E
            ),
            phoneZones = listOf(
                ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.10f, 0.78f, 0.80f, 0.16f),
                ZoneConfig(2, ZoneGroup.GUIDE, true, 0.02f, 0.03f, 0.36f, 0.22f, ttsEnabled = false),
                ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.73f, 0.48f, 0.25f, 0.42f, ttsEnabled = false),
                ZoneConfig(4, ZoneGroup.FREE, false, 0.60f, 0.04f, 0.36f, 0.18f)
            ),
            tvLayouts = listOf(
                TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.12f, 0.82f, 0.76f, 0.14f, 30f),
                TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.02f, 0.03f, 0.35f, 0.19f, 20f),
                TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.74f, 0.48f, 0.23f, 0.40f, 19f),
                TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.62f, 0.04f, 0.34f, 0.16f, 20f)
            )
        ),
        BuiltInGameCatalogEntry(
            packId = PACK_RDR2,
            profileId = GameZoneProfile.ID_STORY_RDR2,
            title = "Red Dead Redemption 2",
            titleFa = "رد دد ردمپشن ۲ (کامل با نامه‌ها و جانبی)",
            seriesFa = "سری Red Dead",
            assetDir = "default_packs/rdr2",
            descriptionFa = "دیالوگ‌های آرتور و دارودسته، مأموریت‌های جانبی، نامه‌ها و دفترچه خاطرات، کنترل اسب و ددآی",
            aiToneDirective = "1899 American Wild West outlaw drama — warm, rugged, literary-yet-spoken Iranian Persian cowboy/outlaw tone (never stiff modern office Persian).",
            gameGlossary = mapOf(
                "Arthur" to "آرتور", "Arthur Morgan" to "آرتور مورگان",
                "Dutch" to "داچ", "John" to "جان", "John Marston" to "جان مارستون",
                "Sadie" to "سیدی", "Hosea" to "هوزیا", "Micah" to "مایکا",
                "Charles" to "چارلز", "Abigail" to "ابیگیل", "Jack" to "جک",
                "Dead Eye" to "دد آی", "Bounty" to "جایزه دستگیری", "Honor" to "شرافت",
                "Camp" to "اردوگاه", "Valentine" to "ولنتاین", "Saint Denis" to "سن دنی",
                "Blackwater" to "بلک‌واتر", "Outlaw" to "یاغی", "Stagecoach" to "دلیجان",
                "Saddle" to "زین اسب", "Tonic" to "معجون", "Stranger Mission" to "مأموریت غریبه"
            ),
            speakerColors = mapOf(
                "آرتور" to 0xFFFFB300, "Arthur" to 0xFFFFB300,
                "داچ" to 0xFFEF4444, "Dutch" to 0xFFEF4444,
                "جان" to 0xFF38BDF8, "John" to 0xFF38BDF8,
                "سیدی" to 0xFFF472B6, "Sadie" to 0xFFF472B6,
                "هوزیا" to 0xFFA3E635, "Hosea" to 0xFFA3E635,
                "مایکا" to 0xFFFF6D00, "Micah" to 0xFFFF6D00,
                "چارلز" to 0xFF2DD4BF, "Charles" to 0xFF2DD4BF
            ),
            phoneZones = listOf(
                ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.06f, 0.77f, 0.88f, 0.17f),
                ZoneConfig(2, ZoneGroup.GUIDE, true, 0.02f, 0.03f, 0.38f, 0.20f, ttsEnabled = false),
                ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.56f, 0.14f, 0.40f, 0.58f, ttsEnabled = false),
                ZoneConfig(4, ZoneGroup.FREE, true, 0.62f, 0.74f, 0.35f, 0.22f, ttsEnabled = false)
            ),
            tvLayouts = listOf(
                TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.08f, 0.81f, 0.84f, 0.15f, 32f),
                TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.02f, 0.04f, 0.36f, 0.18f, 21f),
                TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.58f, 0.14f, 0.38f, 0.56f, 21f),
                TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.64f, 0.74f, 0.33f, 0.20f, 20f)
            )
        ),
        BuiltInGameCatalogEntry(
            packId = PACK_TOMB_RAIDER_2013,
            profileId = "TOMB_RAIDER_2013",
            title = "Tomb Raider (2013)",
            titleFa = "تامب رایدر ۲۰۱۳ (جزیره یاماتای)",
            seriesFa = "سری Tomb Raider",
            assetDir = "default_packs/tomb_raider_2013",
            descriptionFa = "دیالوگ‌های لارا کرافت و راث، دست‌نوشته‌ها و آثار باستانی یاماتای، راهنمای بقا و کمپ",
            aiToneDirective = "Intense survival adventure drama — emotional, cinematic, natural spoken Persian for Lara Croft's survival on Yamatai.",
            gameGlossary = mapOf(
                "Lara" to "لارا", "Lara Croft" to "لارا کرافت", "Roth" to "راث",
                "Sam" to "سم", "Jonah" to "جونا", "Reyes" to "ریس", "Whitman" to "ویتمن",
                "Mathias" to "ماتیاس", "Himiko" to "هیمیکو", "Yamatai" to "یاماتای",
                "Solarii" to "سولاری", "Base Camp" to "کمپ اصلی", "Survival Instinct" to "غریزه بقا",
                "Salvage" to "قطعات بازیافتی", "Relic" to "اثر باستانی", "Pry Axe" to "تبر کوهنوردی"
            ),
            speakerColors = mapOf(
                "لارا" to 0xFF38BDF8, "Lara" to 0xFF38BDF8,
                "راث" to 0xFFFFB300, "Roth" to 0xFFFFB300,
                "سم" to 0xFFF472B6, "Sam" to 0xFFF472B6,
                "جونا" to 0xFF22C55E, "Jonah" to 0xFF22C55E,
                "ماتیاس" to 0xFFEF4444, "Mathias" to 0xFFEF4444
            ),
            phoneZones = listOf(
                ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.08f, 0.78f, 0.84f, 0.16f),
                ZoneConfig(2, ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.42f, 0.18f, ttsEnabled = false),
                ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.14f, 0.20f, 0.72f, 0.52f, ttsEnabled = false),
                ZoneConfig(4, ZoneGroup.FREE, false, 0.58f, 0.04f, 0.39f, 0.18f)
            ),
            tvLayouts = listOf(
                TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.10f, 0.82f, 0.80f, 0.14f, 30f),
                TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.38f, 0.17f, 21f),
                TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.16f, 0.20f, 0.68f, 0.50f, 21f),
                TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.60f, 0.04f, 0.36f, 0.17f, 20f)
            )
        ),
        BuiltInGameCatalogEntry(
            packId = PACK_RISE_TOMB_RAIDER,
            profileId = "RISE_TOMB_RAIDER",
            title = "Rise of the Tomb Raider",
            titleFa = "رایز آو د تامب رایدر (سیبری و کیتژ)",
            seriesFa = "سری Tomb Raider",
            assetDir = "default_packs/rise_tomb_raider",
            descriptionFa = "دیالوگ‌های لارا، جیکوب و ترینیتی، کتیبه‌ها و اسناد کیتژ، مأموریت‌های جانبی و بقا",
            aiToneDirective = "Epic archaeological thriller in freezing Siberia — natural, sharp, cinematic Iranian Persian.",
            gameGlossary = mapOf(
                "Lara" to "لارا", "Jonah" to "جونا", "Jacob" to "جیکوب",
                "Sofia" to "سوفیا", "Ana" to "آنا", "Konstantin" to "کنستانتین",
                "Trinity" to "ترینیتی", "Kitezh" to "کیتژ", "Divine Source" to "منبع الهی",
                "Remnant" to "بازماندگان", "Monolith" to "سنگ‌نوشته", "Mural" to "دیوارنگاره",
                "Challenge Tomb" to "مقبره چالشی", "Base Camp" to "کمپ اصلی"
            ),
            speakerColors = mapOf(
                "لارا" to 0xFF38BDF8, "Lara" to 0xFF38BDF8,
                "جونا" to 0xFF22C55E, "Jonah" to 0xFF22C55E,
                "جیکوب" to 0xFFFFB300, "Jacob" to 0xFFFFB300,
                "کنستانتین" to 0xFFEF4444, "Konstantin" to 0xFFEF4444,
                "آنا" to 0xFFC084FC, "Ana" to 0xFFC084FC
            ),
            phoneZones = listOf(
                ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.08f, 0.78f, 0.84f, 0.16f),
                ZoneConfig(2, ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.42f, 0.18f, ttsEnabled = false),
                ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.14f, 0.20f, 0.72f, 0.52f, ttsEnabled = false),
                ZoneConfig(4, ZoneGroup.FREE, false, 0.58f, 0.04f, 0.39f, 0.18f)
            ),
            tvLayouts = listOf(
                TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.10f, 0.82f, 0.80f, 0.14f, 30f),
                TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.38f, 0.17f, 21f),
                TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.16f, 0.20f, 0.68f, 0.50f, 21f),
                TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.60f, 0.04f, 0.36f, 0.17f, 20f)
            )
        ),
        BuiltInGameCatalogEntry(
            packId = PACK_SHADOW_TOMB_RAIDER,
            profileId = "SHADOW_TOMB_RAIDER",
            title = "Shadow of the Tomb Raider",
            titleFa = "شدو آو د تامب رایدر (پایتیتی و جنگل پرو)",
            seriesFa = "سری Tomb Raider",
            assetDir = "default_packs/shadow_tomb_raider",
            descriptionFa = "دیالوگ‌های لارا، جونا و اونوراتو، اسناد مایا و اینکا، مأموریت‌های جانبی پایتیتی و مقبره‌ها",
            aiToneDirective = "Dark jungle adventure & Mayan mythos — fluent, dramatic Iranian Persian localization.",
            gameGlossary = mapOf(
                "Lara" to "لارا", "Jonah" to "جونا", "Dominguez" to "دومینگز",
                "Amaru" to "آمارو", "Unuratu" to "اونوراتو", "Etzli" to "اتزلی",
                "Paititi" to "پایتیتی", "Trinity" to "ترینیتی", "Dagger of Chak Chel" to "خنجر چاک چل",
                "Silver Box of Ix Chel" to "جعبه نقره‌ای ایکس چل", "Kukulkan" to "کوکولکان",
                "Crypt" to "سردابه", "Challenge Tomb" to "مقبره چالشی", "Base Camp" to "کمپ اصلی"
            ),
            speakerColors = mapOf(
                "لارا" to 0xFF38BDF8, "Lara" to 0xFF38BDF8,
                "جونا" to 0xFF22C55E, "Jonah" to 0xFF22C55E,
                "اونوراتو" to 0xFFFFB300, "Unuratu" to 0xFFFFB300,
                "دومینگز" to 0xFFEF4444, "Dominguez" to 0xFFEF4444,
                "اتزلی" to 0xFF2DD4BF, "Etzli" to 0xFF2DD4BF
            ),
            phoneZones = listOf(
                ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.08f, 0.78f, 0.84f, 0.16f),
                ZoneConfig(2, ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.42f, 0.18f, ttsEnabled = false),
                ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.14f, 0.20f, 0.72f, 0.52f, ttsEnabled = false),
                ZoneConfig(4, ZoneGroup.FREE, false, 0.58f, 0.04f, 0.39f, 0.18f)
            ),
            tvLayouts = listOf(
                TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.10f, 0.82f, 0.80f, 0.14f, 30f),
                TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.38f, 0.17f, 21f),
                TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.16f, 0.20f, 0.68f, 0.50f, 21f),
                TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.60f, 0.04f, 0.36f, 0.17f, 20f)
            )
        ),
        BuiltInGameCatalogEntry(
            packId = PACK_RE7_BIOHAZARD,
            profileId = "RE7_BIOHAZARD",
            title = "Resident Evil 7: Biohazard",
            titleFa = "رزیدنت اویل ۷: بایوهازارد",
            seriesFa = "سری Resident Evil",
            assetDir = "default_packs/re7_biohazard",
            descriptionFa = "دیالوگ‌های ایتن، میا و خانواده بیکر، پرونده‌ها و یادداشت‌های عمارت، انتخاب سرم و بقا",
            aiToneDirective = "Claustrophobic Southern Gothic survival horror — tense, panicked, natural colloquial Iranian Persian.",
            gameGlossary = mapOf(
                "Ethan" to "ایتن", "Ethan Winters" to "ایتن وینترز", "Mia" to "میا",
                "Jack" to "جک", "Marguerite" to "مارگریت", "Lucas" to "لوکاس",
                "Zoe" to "زویی", "Eveline" to "اولین", "Baker" to "بیکر",
                "Dulvey" to "دالوی", "Molded" to "مولدد", "Serum" to "سرم",
                "First Aid Med" to "محلول کمک‌های اولیه", "Chem Fluid" to "مایع شیمیایی",
                "Item Box" to "صندوق وسایل", "Cassette Recorder" to "ضبط صوت ذخیره",
                "Scorpion Key" to "کلید عقرب", "Crow Key" to "کلید کلاغ", "Snake Key" to "کلید مار"
            ),
            speakerColors = mapOf(
                "ایتن" to 0xFF38BDF8, "Ethan" to 0xFF38BDF8,
                "میا" to 0xFFF472B6, "Mia" to 0xFFF472B6,
                "جک" to 0xFFEF4444, "Jack" to 0xFFEF4444,
                "مارگریت" to 0xFFFFB300, "Marguerite" to 0xFFFFB300,
                "لوکاس" to 0xFFA3E635, "Lucas" to 0xFFA3E635,
                "زویی" to 0xFF2DD4BF, "Zoe" to 0xFF2DD4BF,
                "اولین" to 0xFFC084FC, "Eveline" to 0xFFC084FC
            ),
            phoneZones = listOf(
                ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.08f, 0.78f, 0.84f, 0.16f),
                ZoneConfig(2, ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.44f, 0.16f, ttsEnabled = false),
                ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.14f, 0.18f, 0.72f, 0.56f, ttsEnabled = false),
                ZoneConfig(4, ZoneGroup.FREE, true, 0.56f, 0.04f, 0.41f, 0.18f, ttsEnabled = false)
            ),
            tvLayouts = listOf(
                TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.10f, 0.82f, 0.80f, 0.14f, 30f),
                TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.40f, 0.16f, 21f),
                TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.16f, 0.18f, 0.68f, 0.54f, 21f),
                TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.58f, 0.04f, 0.39f, 0.17f, 20f)
            )
        ),
        BuiltInGameCatalogEntry(
            packId = PACK_RE8_VILLAGE,
            profileId = "RE8_VILLAGE",
            title = "Resident Evil Village",
            titleFa = "رزیدنت اویل ویلیج (۸)",
            seriesFa = "سری Resident Evil",
            assetDir = "default_packs/re8_village",
            descriptionFa = "دیالوگ‌های ایتن، کریس ردفیلد، دوک و لردها، پرونده‌ها و یادداشت‌های قلعه و روستا، ساخت‌وساز",
            aiToneDirective = "Dark Gothic European survival horror action — dramatic, urgent, fluent Iranian Persian.",
            gameGlossary = mapOf(
                "Ethan" to "ایتن", "Rose" to "رز", "Mia" to "میا",
                "Chris" to "کریس", "Chris Redfield" to "کریس ردفیلد",
                "Duke" to "دوک", "Dimitrescu" to "دیمیترسکو", "Heisenberg" to "هایزنبرگ",
                "Miranda" to "میراندا", "Moreau" to "مورو", "Beneviento" to "بنه‌وینتو",
                "Lycan" to "لایکن", "Megamycete" to "مگامایست", "Flask" to "شیشه حاوی رز",
                "Lei" to "لی", "Typewriter" to "ماشین تحریر ذخیره", "Crafting" to "ساخت‌وساز"
            ),
            speakerColors = mapOf(
                "ایتن" to 0xFF38BDF8, "Ethan" to 0xFF38BDF8,
                "کریس" to 0xFF22C55E, "Chris" to 0xFF22C55E,
                "دوک" to 0xFFFFB300, "Duke" to 0xFFFFB300,
                "دیمیترسکو" to 0xFFEF4444, "Dimitrescu" to 0xFFEF4444,
                "هایزنبرگ" to 0xFFFF6D00, "Heisenberg" to 0xFFFF6D00,
                "میراندا" to 0xFFC084FC, "Miranda" to 0xFFC084FC
            ),
            phoneZones = listOf(
                ZoneConfig(1, ZoneGroup.SUBTITLE, true, 0.08f, 0.78f, 0.84f, 0.16f),
                ZoneConfig(2, ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.44f, 0.16f, ttsEnabled = false),
                ZoneConfig(3, ZoneGroup.OBJECTIVE, true, 0.14f, 0.18f, 0.72f, 0.56f, ttsEnabled = false),
                ZoneConfig(4, ZoneGroup.FREE, true, 0.56f, 0.04f, 0.41f, 0.18f, ttsEnabled = false)
            ),
            tvLayouts = listOf(
                TvGroupLayoutSpec(ZoneGroup.SUBTITLE, true, 0.10f, 0.82f, 0.80f, 0.14f, 30f),
                TvGroupLayoutSpec(ZoneGroup.GUIDE, true, 0.03f, 0.04f, 0.40f, 0.16f, 21f),
                TvGroupLayoutSpec(ZoneGroup.OBJECTIVE, true, 0.16f, 0.18f, 0.68f, 0.54f, 21f),
                TvGroupLayoutSpec(ZoneGroup.FREE, true, 0.58f, 0.04f, 0.39f, 0.17f, 20f)
            )
        )
    )

    private val byPackId: Map<String, BuiltInGameCatalogEntry> = ALL_GAMES.associateBy { it.packId }
    private val byProfileId: Map<String, BuiltInGameCatalogEntry> = ALL_GAMES.associateBy { it.profileId }

    /**
     * Global merged speaker-color table across all major games (used by both Phone & TV overlays).
     */
    val GLOBAL_SPEAKER_COLORS: Map<String, Long> = buildMap {
        ALL_GAMES.forEach { putAll(it.speakerColors) }
        put("کریتوس", 0xFFEF4444)
        put("آترئوس", 0xFF38BDF8)
        put("گرالت", 0xFFFACC15)
        put("جانی", 0xFFFF6D00)
        put("الی", 0xFF22C55E)
        put("جوئل", 0xFFFFB300)
        put("مستر چیف", 0xFF22C55E)
        put("کورتانا", 0xFF00E5FF)
    }

    fun findByPackId(packId: String): BuiltInGameCatalogEntry? = byPackId[packId]

    fun findByProfileId(profileId: String): BuiltInGameCatalogEntry? = byProfileId[profileId]

    fun findByGameTitle(gameTitle: String): BuiltInGameCatalogEntry? {
        val lower = gameTitle.trim().lowercase()
        if (lower.isBlank()) return null
        return ALL_GAMES.firstOrNull { entry ->
            lower.contains(entry.title.lowercase()) ||
                lower.contains(entry.titleFa.lowercase()) ||
                (entry.packId == PACK_RDR2 && (lower.contains("rdr2") || lower.contains("red dead") || lower.contains("ردد"))) ||
                (entry.packId == PACK_GTA_V && (lower.contains("gta v") || lower.contains("gta 5") || lower.contains("جی‌تی‌ای ۵"))) ||
                (entry.packId == PACK_GTA_IV && (lower.contains("gta iv") || lower.contains("gta 4") || lower.contains("جی‌تی‌ای ۴"))) ||
                (entry.packId == PACK_RE7_BIOHAZARD && (lower.contains("re7") || lower.contains("biohazard") || lower.contains("بایوهازارد") || lower.contains("رزیدنت اویل ۷"))) ||
                (entry.packId == PACK_RE8_VILLAGE && (lower.contains("re8") || lower.contains("village") || lower.contains("ویلیج") || lower.contains("رزیدنت اویل ۸"))) ||
                (entry.packId == PACK_RISE_TOMB_RAIDER && lower.contains("rise")) ||
                (entry.packId == PACK_SHADOW_TOMB_RAIDER && lower.contains("shadow")) ||
                (entry.packId == PACK_TOMB_RAIDER_2013 && (lower.contains("tomb raider") || lower.contains("تامب رایدر")))
        }
    }
}
