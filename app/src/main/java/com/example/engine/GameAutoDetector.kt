package com.example.engine

import java.util.Locale

data class GameAutoDetectionResult(
    val entry: BuiltInGameCatalogEntry,
    val confidenceScore: Int,
    val matchedSignature: String
)

/**
 * Real-time OCR Game & Scene Auto-Detector for the 8 core XboxSub titles.
 *
 * Scans live English OCR lines across all zones (HUD, menus, phone, subtitles) for high-specificity
 * lexical signatures (locations, character names, unique mechanics, titles).
 * - Immediate lock on unambiguous title/proper-noun signatures (weight >= 3)
 * - Corroborated lock after 2 independent signals (total weight >= 3) within a 45s rolling window
 * - Zero false-positive flickering on generic English UI text.
 */
class GameAutoDetector {

    private data class SignatureRule(
        val packId: String,
        val token: String,
        val weight: Int
    )

    private val lock = Any()
    private val scoreWindow = HashMap<String, MutableList<Pair<Long, Pair<String, Int>>>>()
    private var lastDetectedPackId: String = ""

    fun reset() {
        synchronized(lock) {
            scoreWindow.clear()
            lastDetectedPackId = ""
        }
    }

    fun observeOcrText(
        rawText: String,
        currentActivePackId: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): GameAutoDetectionResult? {
        val norm = normalize(rawText)
        if (norm.length < 4) return null

        var bestHit: SignatureRule? = null
        for (rule in SIGNATURE_RULES) {
            if (containsBoundaryToken(norm, rule.token)) {
                if (bestHit == null || rule.weight > bestHit.weight) {
                    bestHit = rule
                }
            }
        }
        val hit = bestHit ?: return null

        synchronized(lock) {
            val cutoff = nowMs - WINDOW_MS
            val bucket = scoreWindow.getOrPut(hit.packId) { mutableListOf() }
            bucket.removeAll { it.first < cutoff }
            // Deduplicate identical signature token within short window so one static HUD badge doesn't double-count
            if (bucket.none { it.second.first == hit.token }) {
                bucket.add(nowMs to (hit.token to hit.weight))
            }
            val totalScore = bucket.sumOf { it.second.second }
            if (totalScore >= LOCK_THRESHOLD) {
                val entry = GameLibraryCatalog.findByPackId(hit.packId) ?: return null
                if (hit.packId != currentActivePackId && hit.packId != lastDetectedPackId) {
                    lastDetectedPackId = hit.packId
                    // Clear competing partial scores after a confident lock
                    scoreWindow.clear()
                    return GameAutoDetectionResult(
                        entry = entry,
                        confidenceScore = totalScore,
                        matchedSignature = hit.token
                    )
                }
            }
        }
        return null
    }

    companion object {
        private const val WINDOW_MS = 45_000L
        private const val LOCK_THRESHOLD = 3

        private fun normalize(raw: String): String =
            raw.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9'\\s-]"), " ")
                .replace(Regex("\\s{2,}"), " ")
                .trim()

        private fun containsBoundaryToken(haystack: String, token: String): Boolean {
            val idx = haystack.indexOf(token)
            if (idx < 0) return false
            val startOk = idx == 0 || !haystack[idx - 1].isLetterOrDigit()
            val endIdx = idx + token.length
            val endOk = endIdx == haystack.length || !haystack[endIdx].isLetterOrDigit()
            return startOk && endOk
        }

        private val SIGNATURE_RULES: List<SignatureRule> = listOf(
            // ==================== GTA V ====================
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "grand theft auto v", 4),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "los santos", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "blaine county", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "vinewood", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "sandy shores", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "paleto bay", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "michael de santa", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "franklin clinton", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "trevor philips", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "snapmatic", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "eyefind", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "ifruit", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "ls customs", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "merryweather", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "lamar davis", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "lester crest", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "simeon", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "lamar", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "lester", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "trevor", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "franklin", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "ammu-nation", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "chop", 1),
            SignatureRule(GameLibraryCatalog.PACK_GTA_V, "heist", 1),

            // ==================== GTA IV ====================
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "grand theft auto iv", 4),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "liberty city", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "niko bellic", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "roman bellic", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "hove beach", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "algonquin", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "alderney", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "star junction", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "little jacob", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "brucie kibbutz", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "dimitri rascalov", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "packie mcreary", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "lcpd", 3),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "niko", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "roman", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "brucie", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "bohan", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "broker", 2),
            SignatureRule(GameLibraryCatalog.PACK_GTA_IV, "vlad", 2),

            // ==================== Red Dead Redemption 2 ====================
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "red dead redemption", 4),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "red dead online", 4),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "van der linde", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "arthur morgan", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "john marston", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "sadie adler", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "micah bell", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "saint denis", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "blackwater", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "horseshoe overlook", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "o'driscoll", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "pinkerton", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "dead eye", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "eagle eye", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "new hanover", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "lemoyne", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "west elizabeth", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "ambarino", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "horse bonding", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "camp ledger", 3),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "dutch", 2),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "arthur", 2),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "hosea", 2),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "valentine", 2),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "strawberry", 2),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "colter", 2),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "compendium", 2),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "satchel", 2),
            SignatureRule(GameLibraryCatalog.PACK_RDR2, "tahiti", 2),

            // ==================== Tomb Raider (2013) ====================
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "yamatai", 3),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "himiko", 3),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "solarii", 3),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "sun queen", 3),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "sam nishimura", 3),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "conrad roth", 3),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "shantytown", 3),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "coastal forest", 3),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "mountain village", 2),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "endurance", 2),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "mathias", 2),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "whitman", 2),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "roth", 2),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "pry axe", 2),
            SignatureRule(GameLibraryCatalog.PACK_TOMB_RAIDER_2013, "salvage", 2),

            // ==================== Rise of the Tomb Raider ====================
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "rise of the tomb raider", 4),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "kitezh", 3),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "divine source", 3),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "geothermal valley", 3),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "siberian wilderness", 3),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "soviet installation", 3),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "prophet's tomb", 3),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "baba yaga", 3),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "konstantin", 3),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "remnant", 2),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "byzantine", 2),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "croft manor", 2),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "trinity", 1),
            SignatureRule(GameLibraryCatalog.PACK_RISE_TOMB_RAIDER, "sofia", 2),

            // ==================== Shadow of the Tomb Raider ====================
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "shadow of the tomb raider", 4),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "paititi", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "kuwaq yaku", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "cozumel", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "unuratu", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "dominguez", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "kukulkan", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "yaaxil", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "ix chel", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "chak chel", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "mission of san juan", 3),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "cenote", 2),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "porvenir", 2),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "amaro", 2),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "rourke", 2),
            SignatureRule(GameLibraryCatalog.PACK_SHADOW_TOMB_RAIDER, "lara croft", 1),

            // ==================== Resident Evil 7: Biohazard ====================
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "resident evil 7", 4),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "biohazard", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "dulvey", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "jack baker", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "marguerite", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "lucas baker", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "zoe baker", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "eveline", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "mia winters", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "chem fluid", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "psychostimulants", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "molded", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "scorpion key", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "crow key", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "snake key", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "d-series", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "guest house", 2),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "baker", 2),
            SignatureRule(GameLibraryCatalog.PACK_RE7_BIOHAZARD, "first aid med", 2),

            // ==================== Resident Evil Village ====================
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "resident evil village", 4),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "castle dimitrescu", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "dimitrescu", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "mother miranda", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "karl heisenberg", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "heisenberg", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "beneviento", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "moreau", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "the duke", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "duke's emporium", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "megamycete", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "cadou", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "lycan", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "hound wolf", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "rosemary", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "ceremony site", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "four lords", 3),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "chris redfield", 2),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "ethan winters", 2),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "miranda", 2),
            SignatureRule(GameLibraryCatalog.PACK_RE8_VILLAGE, "lei", 1)
        )
    }
}
