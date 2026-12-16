package com.dataeater.app.data

import java.io.File

/** One pack/collection opening transaction. No UI state, licence cache or persistent writes.
 * Dependencies are injectable so refusal, budget and cancellation paths are testable.
 */
object DatabaseOpening {
    data class Candidate(val displayName: String, val file: File)
    sealed class Result {
        data object Empty : Result()
        data class Ready(val database: DatabaseReader.OpenedDatabase) : Result()
        data class Locked(val status: DatabaseLock.Status.Locked) : Result()
    }

    fun open(
        selected: String,
        available: List<Candidate>,
        multiple: Set<String>,
        unlock: (File, DatabaseLock.Status.Locked) -> DatabaseReader.OpenedDatabase?,
        inspect: (File) -> DatabaseLock.Status = DatabaseLock::inspect,
        read: (File) -> DatabaseReader.OpenedDatabase = DatabaseReader::openFile,
        checkpoint: () -> Unit = {},
    ): Result {
        checkpoint()
        if (selected.isBlank()) return Result.Empty
        if (selected == DatabaseChoice.ALL) {
            if (multiple.isEmpty()) return Result.Empty
            val opened = mutableListOf<DatabaseReader.OpenedDatabase>()
            val excluded = (multiple - available.map { it.displayName }.toSet()).toMutableList()
            var bytes = 0L; var passages = 0L
            for (candidate in available.filter { it.displayName in multiple }) {
                checkpoint()
                val value = when (val status = inspect(candidate.file)) {
                    is DatabaseLock.Status.Open -> read(candidate.file)
                    is DatabaseLock.Status.Locked -> unlock(candidate.file, status)
                    is DatabaseLock.Status.Unreadable -> throw DatabaseReader.DataEaterException("${candidate.displayName}: ${status.reason}")
                }
                checkpoint()
                if (value == null) excluded += candidate.displayName
                else {
                    bytes += value.chunks.sumOf { (it.text.toByteArray(Charsets.UTF_8).size + it.searchContext.toByteArray(Charsets.UTF_8).size).toLong() }
                    passages += value.chunks.size
                    DatabaseCollection.checkSize(bytes, passages)
                    opened += value
                }
            }
            if (opened.isEmpty()) throw DatabaseReader.DataEaterException("No database is unlocked. Choose a database and enter its Unlock Code first.")
            val combined = DatabaseCollection.combine(opened, excluded)
            checkpoint()
            return Result.Ready(combined)
        }
        val chosen = available.firstOrNull { it.displayName == selected }
            ?: throw IllegalStateException("The database file is no longer there.")
        val result = when (val status = inspect(chosen.file)) {
            is DatabaseLock.Status.Open -> Result.Ready(read(chosen.file))
            is DatabaseLock.Status.Locked -> unlock(chosen.file, status)?.let { Result.Ready(it) } ?: Result.Locked(status)
            is DatabaseLock.Status.Unreadable -> throw DatabaseReader.DataEaterException(status.reason)
        }
        checkpoint()
        return result
    }
}
