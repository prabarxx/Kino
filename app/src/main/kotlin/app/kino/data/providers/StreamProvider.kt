package app.kino.data.providers

import app.kino.data.model.EmbedCandidate
import app.kino.data.model.MediaQuery
import app.kino.data.model.ProviderId
import java.text.Normalizer

interface StreamProvider {
    val id: ProviderId
    suspend fun findEmbeds(query: MediaQuery): List<EmbedCandidate>
}

object ProviderMatching {
    private val YEAR_SUFFIX_REGEX = Regex("""\s*\(\d{4}\)\s*$""")
    private val DIACRITICS_REGEX = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9\s]""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    fun decodeHtmlEntities(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("&#038;", "&")
            .replace("&#38;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#8217;", "'")
            .replace("&#8211;", "-")
            .replace("&#8212;", "-")
    }

    fun normalizeTitle(raw: String): String {
        val decoded = decodeHtmlEntities(raw)
        val noYear = decoded.replace(YEAR_SUFFIX_REGEX, "")
        val decomposed = Normalizer.normalize(noYear, Normalizer.Form.NFD)
        return decomposed
            .replace(DIACRITICS_REGEX, "")
            .lowercase()
            .replace('&', ' ')
            .replace(NON_ALNUM_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    /**
     * Genera términos de búsqueda progresivos (título completo ES/EN, prefijo antes de ':' y palabra clave)
     * para encontrar títulos híbridos (ej. "Dune: Parte dos") o con entidades HTML ("Deadpool &amp; Wolverine").
     */
    fun buildSearchTerms(query: MediaQuery): List<String> {
        val raw = mutableListOf<String>()
        val es = query.titleEs.trim()
        val orig = query.originalTitle.trim()

        if (es.isNotBlank()) raw.add(es)
        if (orig.isNotBlank()) raw.add(orig)

        // Prefijos antes de ':' o ' - ' (ej. "Duna: Parte dos" -> "Duna", "Dune: Part Two" -> "Dune")
        for (title in listOf(es, orig)) {
            val prefix = title.substringBefore(':').substringBefore(" - ").trim()
            if (prefix.length >= 3 && prefix != title) raw.add(prefix)
        }

        // Primera palabra distintiva si contiene '&' o ' y ' (ej. "Deadpool & Wolverine" -> "Deadpool")
        for (title in listOf(orig, es)) {
            if (title.contains('&') || title.contains(" y ", ignoreCase = true)) {
                val head = title.split(Regex("""\s+(?:&|y|and)\s+""", RegexOption.IGNORE_CASE)).firstOrNull()?.trim()
                if (!head.isNullOrBlank() && head.length >= 3) raw.add(head)
            }
        }

        return raw.distinctBy { normalizeTitle(it) }.take(5)
    }

    fun extractYear(titleOrDate: String?): Int? {
        if (titleOrDate.isNullOrBlank()) return null
        val match = Regex("""\b(19\d{2}|20\d{2})\b""").find(titleOrDate)
        return match?.groupValues?.get(1)?.toIntOrNull()
    }

    /**
     * Calcula una puntuación de coincidencia (0..160) entre un resultado de un proveedor
     * y la consulta de TMDB (título en español, título original y año).
     */
    fun scoreCandidate(
        candidateTitle: String,
        candidateOriginalTitle: String?,
        candidateYear: Int?,
        query: MediaQuery,
    ): Int {
        val normEs = normalizeTitle(query.titleEs)
        val normOrig = normalizeTitle(query.originalTitle)
        val candNorm = normalizeTitle(candidateTitle)
        val candOrigNorm = candidateOriginalTitle?.let(::normalizeTitle).orEmpty()

        val targets = listOf(normEs, normOrig).filter { it.isNotBlank() }.distinct()
        val candidates = listOf(candNorm, candOrigNorm).filter { it.isNotBlank() }.distinct()

        var titleScore = 0
        for (target in targets) {
            for (cand in candidates) {
                val s = when {
                    cand == target -> 100
                    cand.startsWith("$target ") || target.startsWith("$cand ") -> 80
                    cand.contains(target) || target.contains(cand) -> 68
                    else -> {
                        val tTokens = target.split(" ").filter { it.length > 1 }.toSet()
                        val cTokens = cand.split(" ").filter { it.length > 1 }.toSet()
                        if (tTokens.isEmpty() || cTokens.isEmpty()) 0
                        else {
                            val inter = tTokens.intersect(cTokens).size.toDouble()
                            val union = tTokens.union(cTokens).size.toDouble()
                            ((inter / union) * 85.0).toInt()
                        }
                    }
                }
                if (s > titleScore) titleScore = s
            }
        }

        // Coincidencia híbrida ES+EN (ej. "Dune: Parte dos" vs titleEs="Duna: Parte dos" + orig="Dune: Part Two")
        if (titleScore < 80 && normEs.isNotBlank() && normOrig.isNotBlank() && candNorm.isNotBlank()) {
            val combinedTargetTokens = (normEs.split(" ") + normOrig.split(" ")).filter { it.length > 1 }.toSet()
            val candTokens = candNorm.split(" ").filter { it.length > 1 }.toSet()
            if (candTokens.isNotEmpty() && combinedTargetTokens.isNotEmpty()) {
                val matched = candTokens.count { it in combinedTargetTokens }.toDouble()
                val ratio = matched / candTokens.size.toDouble()
                val hybridScore = (ratio * 85.0).toInt()
                if (hybridScore > titleScore) titleScore = hybridScore
            }
        }

        // Evitar falsos positivos entre secuelas (ej. "Parte dos" vs "Parte tres", "2" vs "3")
        val querySequel = extractSequelNumber(normEs) ?: extractSequelNumber(normOrig)
        val candSequel = extractSequelNumber(candNorm) ?: extractSequelNumber(candOrigNorm)
        if (querySequel != null && candSequel != null && querySequel != candSequel) {
            return 0
        }
        if ((querySequel != null && querySequel > 1 && candSequel == null) ||
            (candSequel != null && candSequel > 1 && querySequel == null)
        ) {
            return 0
        }

        if (titleScore < 45) return 0

        val qYear = query.year
        val yearBonus = when {
            qYear == null || candidateYear == null -> 0
            candidateYear == qYear -> 40
            kotlin.math.abs(candidateYear - qYear) == 1 -> 15
            else -> -60
        }

        return (titleScore + yearBonus).coerceAtLeast(0)
    }

    private fun extractSequelNumber(normalizedTitle: String): Int? {
        if (normalizedTitle.isBlank()) return null
        val tokens = normalizedTitle.split(" ")
        for (i in tokens.indices.reversed()) {
            val t = tokens[i]
            val prev = tokens.getOrNull(i - 1)
            when (t) {
                "2", "ii" -> return 2
                "3", "iii" -> return 3
                "4", "iv" -> return 4
                "5", "v" -> return 5
                "6", "vi" -> return 6
                "dos", "two" -> if (prev in setOf("parte", "part", "capitulo", "chapter", "volumen", "vol")) return 2
                "tres", "three" -> if (prev in setOf("parte", "part", "capitulo", "chapter", "volumen", "vol")) return 3
                "cuatro", "four" -> if (prev in setOf("parte", "part", "capitulo", "chapter", "volumen", "vol")) return 4
            }
        }
        return null
    }

    /**
     * Filtro estricto de Español Latino (sin castellano-only, sin subtitulado-only, sin inglés-only).
     * Permite pistas "Latino" y "Dual" (Latino + Inglés), ya que el reproductor fuerza la pista "es".
     */
    fun isLatinoAudio(rawLanguage: String?, allowBlank: Boolean = false): Boolean {
        val norm = normalizeTitle(rawLanguage.orEmpty())
        if (norm.isBlank()) return allowBlank
        if (norm.contains("latino") || norm.contains("lat")) return true
        if (norm.contains("dual") && !norm.contains("castellano") && !norm.contains("subtitulado")) return true
        return false
    }
}
