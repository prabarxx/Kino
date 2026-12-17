package app.kino.data.extractors

import app.kino.data.model.EmbedCandidate
import app.kino.data.model.ResolvedStream

interface HostExtractor {
    fun canHandle(embedUrl: String): Boolean
    suspend fun extract(candidate: EmbedCandidate): ResolvedStream?
}

object ExtractorUtils {
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

    /**
     * Desempaca bloques estándar Dean Edwards Packer:
     * `eval(function(p,a,c,k,e,d){...}('payload',radix,count,'symtab'.split('|')))`
     */
    fun unpackDeanEdwards(html: String): String {
        val packedRegex = Regex(
            """eval\(function\(p,a,c,k,e,[dr]\)\{.*?\}\(\s*'((?:\\.|[^'])*)'\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*'((?:\\.|[^'])*)'\.split\('\|'\)""",
            RegexOption.DOT_MATCHES_ALL,
        )
        val sb = StringBuilder()
        for (match in packedRegex.findAll(html)) {
            val payload = match.groupValues[1]
            val radix = match.groupValues[2].toIntOrNull() ?: 36
            val symtab = match.groupValues[4].split('|')
            var result = payload
            for (i in symtab.indices.reversed()) {
                val replacement = symtab[i]
                if (replacement.isNotEmpty()) {
                    val token = encodeBase(i, radix)
                    result = result.replace(Regex("\\b${Regex.escape(token)}\\b"), Regex.escapeReplacement(replacement))
                }
            }
            sb.append(result).append('\n')
        }
        return sb.toString()
    }

    private fun encodeBase(num: Int, base: Int): String {
        val chars = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        if (num < base) return chars[num].toString()
        return encodeBase(num / base, base) + chars[num % base]
    }

    fun originOf(url: String): String {
        return Regex("""^(https?://[^/]+)""").find(url)?.groupValues?.get(1) ?: url
    }

    fun padBase64(input: String): String {
        val trimmed = input.trim()
        val rem = trimmed.length % 4
        return if (rem == 0) trimmed else trimmed + "=".repeat(4 - rem)
    }
}
