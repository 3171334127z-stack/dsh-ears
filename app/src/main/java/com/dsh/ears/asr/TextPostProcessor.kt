package com.dsh.ears.asr

/**
 * Pure Kotlin post-processor for ASR text output:
 * - Strips SenseVoice control tags (<|zh|>, <|NEUTRAL|>, <|Speech|>, etc.) and extracts language
 * - Filters low-information, punctuation-only, filler-repeat, and likely music hallucinations
 * - Deduplicates adjacent identical or heavily overlapping segments
 * - Merges short fragments emitted inside the same speaking window
 */
class TextPostProcessor(
    private val mergeWindowMs: Long = 1200L,
    private val dedupeWindowMs: Long = 6000L,
    private val maxHistory: Int = 8,
) {
    data class CleanedText(
        val text: String,
        val language: String,
    )

    data class ProcessedFinal(
        val text: String,
        val language: String,
        val startMs: Long,
        val endMs: Long,
        val mergedWithPrevious: Boolean,
    )

    private data class RecentItem(
        val normalized: String,
        val raw: String,
        val language: String,
        val startMs: Long,
        val endMs: Long,
    )

    private val recent = ArrayDeque<RecentItem>()

    fun clean(rawText: String, rawLang: String = "", preferredLanguage: String = "auto"): CleanedText {
        var detectedLang = normalizeLanguageTag(rawLang)
        val tagRegex = Regex("<\\|([^|>]+)\\|>")
        val tags = tagRegex.findAll(rawText).map { it.groupValues[1] }.toList()
        if (detectedLang == "auto") {
            for (tag in tags) {
                val mapped = normalizeLanguageTag(tag)
                if (mapped != "auto") {
                    detectedLang = mapped
                    break
                }
            }
        }
        val stripped = tagRegex.replace(rawText, " ")
            .replace(Regex("[♪♫♩♬🎵🎶]+"), " ")
            .replace(Regex("\\[(音乐|music|applause|laughter|掌声|笑声|静音|silence)]", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val finalLang = when {
            detectedLang != "auto" -> detectedLang
            preferredLanguage != "auto" -> preferredLanguage
            else -> inferLanguageHeuristic(stripped)
        }
        return CleanedText(text = stripped, language = finalLang)
    }

    /** Returns true if text is too empty, repetitive, or low-information (common music hallucinations). */
    fun isHallucinationOrLowInfo(text: String): Boolean {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return true

        val alnumOrCjk = cleaned.filter { it.isLetterOrDigit() || isCjkOrKana(it) }
        if (alnumOrCjk.isEmpty()) return true

        // Suppress isolated single filler interjections commonly hallucinated on background music
        val lower = alnumOrCjk.lowercase()
        if (lower in SINGLE_FILLER_NOISE) return true

        // Suppress excessive single-character repetition (e.g., "啊啊啊啊啊", "嗯嗯嗯嗯", "aaaaaa")
        if (lower.length >= 4 && lower.toSet().size == 1) return true
        if (hasExcessiveCharRepeat(lower)) return true

        // Suppress repeating short n-gram loops (e.g., "la la la la", "哈喽哈喽哈喽哈喽")
        if (hasRepeatingPattern(cleaned)) return true

        return false
    }

    /**
     * Filters, deduplicates, and optionally merges short adjacent utterances.
     * Returns null if suppressed.
     */
    fun processFinal(
        rawText: String,
        rawLang: String = "",
        preferredLanguage: String = "auto",
        startMs: Long,
        endMs: Long,
    ): ProcessedFinal? {
        val cleaned = clean(rawText, rawLang, preferredLanguage)
        if (isHallucinationOrLowInfo(cleaned.text)) return null

        val norm = normalizeForCompare(cleaned.text)
        if (norm.isEmpty()) return null

        // Purge expired entries
        while (recent.isNotEmpty() && endMs - recent.first().endMs > dedupeWindowMs) {
            recent.removeFirst()
        }

        // Exact duplicate check within dedupe window
        if (recent.any { it.normalized == norm }) return null

        // High-overlap containment duplicate check with immediately preceding utterance
        val last = recent.lastOrNull()
        if (last != null) {
            if (norm.length >= 4 && last.normalized.endsWith(norm)) return null
            if (last.normalized.length >= 4 && norm.startsWith(last.normalized) &&
                startMs - last.endMs <= mergeWindowMs
            ) {
                recent.removeLast()
                recent.addLast(
                    RecentItem(
                        normalized = norm,
                        raw = cleaned.text,
                        language = cleaned.language,
                        startMs = last.startMs,
                        endMs = endMs,
                    )
                )
                return ProcessedFinal(
                    text = cleaned.text,
                    language = cleaned.language,
                    startMs = last.startMs,
                    endMs = endMs,
                    mergedWithPrevious = true,
                )
            }

            // Merge short fragments inside the same speaking window
            val gap = startMs - last.endMs
            val isShortFragment = last.raw.length <= 12 || cleaned.text.length <= 8
            val sameWindow = gap in 0..mergeWindowMs
            val compatibleLang = last.language == cleaned.language ||
                last.language == "auto" || cleaned.language == "auto"
            val notSentenceEnd = !last.raw.endsWith('。') && !last.raw.endsWith('！') &&
                !last.raw.endsWith('？') && !last.raw.endsWith('.') &&
                !last.raw.endsWith('!') && !last.raw.endsWith('?')
            if (sameWindow && isShortFragment && compatibleLang && notSentenceEnd &&
                last.raw.length + cleaned.text.length <= 120
            ) {
                val sep = if (needsSpaceBetween(last.raw, cleaned.text)) " " else ""
                val mergedText = "${last.raw}$sep${cleaned.text}"
                val mergedNorm = normalizeForCompare(mergedText)
                recent.removeLast()
                recent.addLast(
                    RecentItem(
                        normalized = mergedNorm,
                        raw = mergedText,
                        language = if (cleaned.language != "auto") cleaned.language else last.language,
                        startMs = last.startMs,
                        endMs = endMs,
                    )
                )
                return ProcessedFinal(
                    text = mergedText,
                    language = if (cleaned.language != "auto") cleaned.language else last.language,
                    startMs = last.startMs,
                    endMs = endMs,
                    mergedWithPrevious = true,
                )
            }
        }

        recent.addLast(
            RecentItem(
                normalized = norm,
                raw = cleaned.text,
                language = cleaned.language,
                startMs = startMs,
                endMs = endMs,
            )
        )
        while (recent.size > maxHistory) {
            recent.removeFirst()
        }

        return ProcessedFinal(
            text = cleaned.text,
            language = cleaned.language,
            startMs = startMs,
            endMs = endMs,
            mergedWithPrevious = false,
        )
    }

    fun reset() {
        recent.clear()
    }

    private fun normalizeLanguageTag(raw: String): String {
        val cleaned = raw.lowercase().trim().removePrefix("<|").removeSuffix("|>")
        return when (cleaned) {
            "zh", "yue", "cn", "zh-cn", "zh-tw" -> "zh"
            "en", "en-us", "en-gb" -> "en"
            "ja", "jp", "ja-jp" -> "ja"
            "ko", "kr" -> "ko"
            else -> "auto"
        }
    }

    private fun inferLanguageHeuristic(text: String): String {
        if (text.isEmpty()) return "auto"
        var hasKana = false
        var cjkCount = 0
        var latinCount = 0
        for (ch in text) {
            when {
                ch in '\u3040'..'\u30ff' -> hasKana = true
                ch in '\u4e00'..'\u9fff' -> cjkCount++
                ch in 'a'..'z' || ch in 'A'..'Z' -> latinCount++
            }
        }
        return when {
            hasKana -> "ja"
            cjkCount > 0 -> "zh"
            latinCount > 0 -> "en"
            else -> "auto"
        }
    }

    private fun normalizeForCompare(text: String): String {
        return text.lowercase().filter { it.isLetterOrDigit() || isCjkOrKana(it) }
    }

    private fun isCjkOrKana(ch: Char): Boolean {
        return ch in '\u4e00'..'\u9fff' || ch in '\u3040'..'\u30ff' || ch in '\uac00'..'\ud7af'
    }

    private fun needsSpaceBetween(left: String, right: String): Boolean {
        val l = left.lastOrNull() ?: return false
        val r = right.firstOrNull() ?: return false
        return (l.isLetterOrDigit() && r.isLetterOrDigit()) && !(isCjkOrKana(l) && isCjkOrKana(r))
    }

    private fun hasExcessiveCharRepeat(s: String): Boolean {
        if (s.length < 5) return false
        var run = 1
        for (i in 1 until s.length) {
            if (s[i] == s[i - 1]) {
                run++
                if (run >= 5) return true
            } else {
                run = 1
            }
        }
        return false
    }

    private fun hasRepeatingPattern(text: String): Boolean {
        val words = text.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size >= 4) {
            val distinct = words.toSet().size
            if (distinct == 1) return true
            if (words.size >= 6 && distinct <= 2) return true
        }
        val compact = normalizeForCompare(text)
        if (compact.length >= 8) {
            for (unitLen in 2..4) {
                val unit = compact.take(unitLen)
                val repeats = compact.length / unitLen
                if (repeats >= 4 && unit.repeat(repeats) == compact.take(unitLen * repeats)) {
                    return true
                }
            }
        }
        return false
    }

    companion object {
        private val SINGLE_FILLER_NOISE = setOf(
            "嗯", "啊", "哦", "呃", "唉", "哼", "呀", "啦", "啦啦",
            "uh", "um", "hm", "hmm", "ah", "oh", "la",
        )
    }
}
