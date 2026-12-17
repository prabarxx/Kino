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

    fun normalizeTitle(raw: String): String {
        val noYear = raw.replace(YEAR_SUFFIX_REGEX, "")
        val decomposed = Normalizer.normalize(noYear, Normalizer.Form.NFD)
        return decomposed
            .replace(DIACRITICS_REGEX, "")
            .lowercase()
            .replace('&', ' ')
            .replace(NON_ALNUM_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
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

        if (titleScore < 35) return 0

        val qYear = query.year
        val yearBonus = when {
            qYear == null || candidateYear == null -> 0
            candidateYear == qYear -> 40
            kotlin.math.abs(candidateYear - qYear) == 1 -> 20
            kotlin.math.abs(candidateYear - qYear) <= 2 -> 0
            else -> -55
        }

        return (titleScore + yearBonus).coerceAtLeast(0)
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
