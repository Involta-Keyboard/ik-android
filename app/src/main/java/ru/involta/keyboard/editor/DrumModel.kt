package ru.involta.keyboard.editor

import ru.involta.keyboard.candidates.Candidate

/**
 * Open spec conflict Q12 (private docs, ask the owner): which rows the drum has.
 * - [CONTRACT_P10]: p.7/p.10 — current text, candidates, last row «Ввести вручную» (black);
 *   deletion only by the separate down gesture.
 * - [MOCKUP_03A]: 03A — «Удалить» (red) above the current text, candidates, «Заменить» (blue).
 * The gesture itself is the same in both: touch + up opens the drum, down before it opens is
 * the delete preview, inside the drum down scrolls back.
 */
enum class DrumStyle { CONTRACT_P10, MOCKUP_03A }

/**
 * Q12, the visual half: [MOCKUP_03A] = matte drum panel over the word, serif 26 (Georgia-like,
 * weight 500), bottom bar «← Отменить / Далее →»; [CONTRACT_P10] = sans-serif 24 sp, plain
 * drum below the word with lines around the centre row, only «Далее →» at the top right.
 */
enum class EditorLook { CONTRACT_P10, MOCKUP_03A }

data class DrumRow(val kind: Kind, val text: String, val candidateIndex: Int = -1, val sources: Set<String> = emptySet()) {
    enum class Kind { CANDIDATE, MANUAL, DELETE }
}

/** The frozen row list of one drum gesture (order never changes under the finger). */
class DrumModel(val rows: List<DrumRow>, val initial: Int) {
    companion object {
        const val MANUAL_P10 = "Ввести вручную"
        const val MANUAL_03A = "Заменить"
        const val DELETE_03A = "Удалить"

        /**
         * [candidates] come from CandidateProvider.candidatesFor: the first is the current text.
         * Duplicates and blanks are dropped; at most [max] candidate rows are kept.
         */
        fun build(current: String, candidates: List<Candidate>, style: DrumStyle, max: Int = GestureConfig.DRUM_MAX_CANDIDATES): DrumModel {
            val seen = HashSet<String>()
            val cands = ArrayList<DrumRow>()
            val all = if (candidates.firstOrNull()?.text == current) candidates
            else listOf(Candidate(current, setOf("current"), 0f)) + candidates
            for (c in all) {
                if (c.text.isBlank() || !seen.add(c.text)) continue
                cands.add(DrumRow(DrumRow.Kind.CANDIDATE, c.text, cands.size, c.sources))
                if (cands.size == max) break
            }
            return when (style) {
                DrumStyle.CONTRACT_P10 -> DrumModel(cands + DrumRow(DrumRow.Kind.MANUAL, MANUAL_P10), 0)
                DrumStyle.MOCKUP_03A -> DrumModel(
                    listOf(DrumRow(DrumRow.Kind.DELETE, DELETE_03A)) + cands + DrumRow(DrumRow.Kind.MANUAL, MANUAL_03A), 1,
                )
            }
        }
    }

    fun track(m: GestureMetrics) = DrumTrack(m.drumStep, m.drumHysteresis, initial, 0, rows.lastIndex)
}
