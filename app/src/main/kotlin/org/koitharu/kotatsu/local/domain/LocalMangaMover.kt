package org.koitharu.kotatsu.local.domain

import java.io.File
import java.io.IOException

/**
 * Moves a downloaded manga (a directory or a single archive file) into another folder.
 *
 * Pure file-system logic with no Android or database dependencies, so it can be unit-tested.
 * All functions are blocking and must be called on a background dispatcher.
 */
internal object LocalMangaMover {

	/** True if [source] already sits directly inside [targetDir]. */
	fun isInDirectory(source: File, targetDir: File): Boolean {
		val parent = source.absoluteFile.parentFile ?: return false
		return parent.canonicalFile == targetDir.canonicalFile
	}

	/**
	 * Picks a free destination for [source] inside [targetDir], mirroring the naming used by
	 * LocalMangaOutput: the source name first, then `name_1`, `name_2`, and so on. For archives
	 * the suffix goes before the extension (`name_1.cbz`). A name counts as taken when either the
	 * entry itself or its sibling form (a directory `name` next to an archive `name.cbz`) exists.
	 */
	fun resolveDestination(source: File, targetDir: File): File {
		val fileName = source.name
		val extension = if (source.isDirectory) {
			""
		} else {
			fileName.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
		}
		val stem = if (extension.isEmpty()) fileName else fileName.removeSuffix(extension)
		var i = 0
		while (true) {
			val base = if (i == 0) stem else "${stem}_$i"
			val candidate = File(targetDir, base + extension)
			val sibling = File(targetDir, if (extension.isEmpty()) "$base.cbz" else base)
			if (!candidate.exists() && !sibling.exists()) {
				return candidate
			}
			i++
		}
	}

	/**
	 * Moves [source] into [targetDir] and returns the destination file.
	 *
	 * Tries a plain rename first; if that fails (e.g. another volume), falls back to copying.
	 * The copy is verified against the source (file count and total size) before the source is
	 * deleted, so a failed copy never destroys the original.
	 */
	fun move(
		source: File,
		targetDir: File,
		rename: (File, File) -> Boolean = { s, d -> s.renameTo(d) },
	): File {
		val destination = resolveDestination(source, targetDir)
		if (rename(source, destination)) {
			return destination
		}
		copyVerified(source, destination)
		if (!source.delete() && !source.deleteRecursively()) {
			// The verified copy stays in place; the caller reports this item as failed
			// rather than risking data loss by forcing the source away.
			throw IOException("Unable to delete the source after copying: $source")
		}
		return destination
	}

	private fun copyVerified(source: File, destination: File) {
		val copied = if (source.isDirectory) {
			source.copyRecursively(destination, overwrite = false)
		} else {
			runCatching {
				source.copyTo(destination, overwrite = false)
				true
			}.getOrDefault(false)
		}
		if (!copied || contentStats(source) != contentStats(destination)) {
			destination.deleteRecursively()
			throw IOException("Unable to copy $source to $destination")
		}
	}

	/** (file count, total size in bytes) of a file or a directory tree. */
	private fun contentStats(file: File): Pair<Int, Long> {
		if (!file.isDirectory) {
			return 1 to file.length()
		}
		var count = 0
		var size = 0L
		file.walkTopDown().forEach {
			if (it.isFile) {
				count++
				size += it.length()
			}
		}
		return count to size
	}
}
