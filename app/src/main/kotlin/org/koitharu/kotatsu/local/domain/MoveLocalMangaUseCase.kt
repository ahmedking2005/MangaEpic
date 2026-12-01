package org.koitharu.kotatsu.local.domain

import androidx.core.net.toFile
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runInterruptible
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.File
import javax.inject.Inject

/**
 * Moves downloaded manga into a user-picked folder.
 *
 * Accepts local manga as well as their remote counterparts (resolved via
 * [LocalMangaRepository.findSavedManga], like [DeleteLocalMangaUseCase] does). A manga that
 * already sits in the target folder is skipped and counts as moved: the requested end state
 * already holds for it. Per-item failures are collected in the [Result] instead of aborting
 * the whole batch.
 */
class MoveLocalMangaUseCase @Inject constructor(
	private val localMangaRepository: LocalMangaRepository,
	private val localMangaIndex: LocalMangaIndex,
	private val settings: AppSettings,
	@LocalStorageChanges private val localStorageChanges: MutableSharedFlow<LocalManga?>,
	private val lock: MangaLock,
) {

	data class Result(
		val moved: Int,
		val failed: Int,
	)

	private enum class Outcome { MOVED, ALREADY_IN_PLACE }

	suspend operator fun invoke(mangaList: List<Manga>, targetDir: File): Result {
		var moved = 0
		var failed = 0
		val relocatedIds = ArrayList<Long>(mangaList.size)
		for (manga in mangaList) {
			val local = if (manga.isLocal) {
				manga
			} else {
				localMangaRepository.findSavedManga(manga)?.manga
			}
			if (local == null) {
				failed++
				continue
			}
			val outcome = lock.withLock(local) {
				runCatchingCancellable { relocate(local, targetDir) }
					.onFailure { it.printStackTraceDebug() }
					.getOrNull()
			}
			when (outcome) {
				Outcome.MOVED -> {
					moved++
					relocatedIds += local.id
				}

				Outcome.ALREADY_IN_PLACE -> moved++
				null -> failed++
			}
		}
		if (relocatedIds.isNotEmpty()) {
			if (targetDir !in settings.userSpecifiedMangaDirectories) {
				settings.userSpecifiedMangaDirectories += targetDir
			}
			for (id in relocatedIds) {
				localMangaIndex.delete(id)
			}
			localStorageChanges.emit(null)
		}
		return Result(moved = moved, failed = failed)
	}

	private suspend fun relocate(manga: Manga, targetDir: File): Outcome {
		val source = manga.url.toUri().toFile()
		check(source.exists()) { "Manga file does not exist: $source" }
		if (LocalMangaMover.isInDirectory(source, targetDir)) {
			return Outcome.ALREADY_IN_PLACE
		}
		runInterruptible(Dispatchers.IO) {
			LocalMangaMover.move(source, targetDir)
		}
		return Outcome.MOVED
	}
}

/** Outcome of a "move to folder" request, reported by the screens' view models to their UI. */
sealed interface MoveLocalMangaOutcome {

	data class Completed(val result: MoveLocalMangaUseCase.Result) : MoveLocalMangaOutcome

	/** The picked folder could not be resolved to a real, writable directory. */
	data object TargetUnavailable : MoveLocalMangaOutcome
}
