package com.dataeater.app.actions

import android.system.Os
import android.system.OsConstants

/** Same private journal on Android 8+, with an explicit directory flush after atomic replacement. */
internal object AndroidSortJournal {
    fun open(session: FileReviewSession, sourceScope: String): SortOperationJournal =
        SortOperationJournal(session.operations, sourceScope, syncDirectory = { folder ->
            val descriptor = Os.open(folder.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
            try {
                require(OsConstants.S_ISDIR(Os.fstat(descriptor).st_mode))
                Os.fsync(descriptor)
            } finally {
                Os.close(descriptor)
            }
        })
}
