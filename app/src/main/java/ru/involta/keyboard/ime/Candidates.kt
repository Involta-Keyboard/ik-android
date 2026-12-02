package ru.involta.keyboard.ime

import android.content.Context
import ru.involta.keyboard.candidates.CandidateProvider
import ru.involta.keyboard.candidates.EditLog

/** The one place that picks the candidate provider and the edit log for the draft editor. */
object Candidates {
    fun provider(context: Context): CandidateProvider = ru.involta.keyboard.candidates.Candidates.provider(context)

    fun editLog(context: Context): EditLog = ru.involta.keyboard.candidates.Candidates.editLog(context)
}
