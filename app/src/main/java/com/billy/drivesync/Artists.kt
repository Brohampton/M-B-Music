package com.billy.drivesync

/**
 * Works out every artist on a song, so "Pop Smoke feat. Lil Tjay" shows up under both
 * Pop Smoke and Lil Tjay in the Artists tab.
 */
object Artists {
    // "feat. X", "ft X", "featuring X", "(with X)"
    private val FEAT = Regex(
        "\\s*[(\\[]?\\s*\\b(?:feat\\.?|ft\\.?|featuring)\\s+|\\s*[(\\[]\\s*with\\s+",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE_FEAT = Regex(
        "[(\\[]\\s*(?:feat\\.?|ft\\.?|featuring|with)\\s+([^)\\]]+)[)\\]]",
        RegexOption.IGNORE_CASE,
    )

    fun split(artistTag: String, title: String = ""): List<String> {
        val out = ArrayList<String>()
        if (artistTag.isNotBlank()) {
            for (piece in artistTag.split(FEAT)) out += splitList(piece.trim().trimEnd(')', ']').trim())
        }
        // Featured artists written in the title: "Dior (feat. 50 Cent)"
        TITLE_FEAT.findAll(title).forEach { m -> out += splitList(m.groupValues[1]) }
        return out.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    }

    private fun splitList(s: String): List<String> {
        val out = ArrayList<String>()
        val hasComma = s.contains(',')
        for (chunk in s.split(';', '/')) {
            val bits = chunk.split(',')
            var i = 0
            while (i < bits.size) {
                var b = bits[i]
                // keep names like "Tyler, The Creator" together
                if (i + 1 < bits.size && bits[i + 1].trim().startsWith("The ", ignoreCase = true)) {
                    b = b + "," + bits[i + 1]
                    i++
                }
                // "A, B & C" → A, B, C   (but "Simon & Garfunkel" stays one artist)
                if (hasComma && b.contains(" & ")) out += b.split(" & ") else out += b
                i++
            }
        }
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** "Pop Smoke - Dior.mp3" → ("Pop Smoke", "Dior") when a file has no artist info. */
    fun fromFileName(fileName: String): Pair<String, String>? {
        val base = fileName.substringBeforeLast('.')
        val idx = base.indexOf(" - ")
        if (idx <= 0 || idx >= base.length - 3) return null
        val artist = base.substring(0, idx).trim().trimStart { it.isDigit() || it == '.' || it == ' ' }
        val title = base.substring(idx + 3).trim()
        return if (artist.isNotEmpty() && title.isNotEmpty()) artist to title else null
    }
}
