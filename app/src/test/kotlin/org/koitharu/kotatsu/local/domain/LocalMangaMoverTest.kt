package org.koitharu.kotatsu.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalMangaMoverTest {

	@get:Rule
	val tempFolder = TemporaryFolder()

	private lateinit var sourceDir: File
	private lateinit var targetDir: File

	@Before
	fun setUp() {
		sourceDir = tempFolder.newFolder("source")
		targetDir = tempFolder.newFolder("target")
	}

	@Test
	fun plainMove_directory() {
		val manga = File(sourceDir, "Manga A").apply {
			mkdir()
			File(this, "index.json").writeText("{}")
			File(this, "chapter1").mkdir()
			File(this, "chapter1/page1.jpg").writeBytes(byteArrayOf(1, 2, 3))
		}
		val destination = LocalMangaMover.move(manga, targetDir)
		assertEquals(File(targetDir, "Manga A"), destination)
		assertTrue(destination.isDirectory)
		assertEquals(3, File(destination, "chapter1/page1.jpg").length())
		assertFalse(manga.exists())
	}

	@Test
	fun plainMove_cbzFile() {
		val manga = File(sourceDir, "Manga B.cbz").apply { writeBytes(byteArrayOf(9, 8, 7, 6)) }
		val destination = LocalMangaMover.move(manga, targetDir)
		assertEquals(File(targetDir, "Manga B.cbz"), destination)
		assertEquals(4, destination.length())
		assertFalse(manga.exists())
	}

	@Test
	fun collision_directoryGetsSuffix() {
		File(targetDir, "Manga A").mkdir()
		File(targetDir, "Manga A_1").mkdir()
		val manga = File(sourceDir, "Manga A").apply {
			mkdir()
			File(this, "index.json").writeText("{}")
		}
		val destination = LocalMangaMover.move(manga, targetDir)
		assertEquals(File(targetDir, "Manga A_2"), destination)
		assertTrue(destination.isDirectory)
		assertFalse(manga.exists())
	}

	@Test
	fun collision_cbzSuffixGoesBeforeExtension() {
		File(targetDir, "Manga B.cbz").writeBytes(byteArrayOf(0))
		val manga = File(sourceDir, "Manga B.cbz").apply { writeBytes(byteArrayOf(1)) }
		val destination = LocalMangaMover.move(manga, targetDir)
		assertEquals(File(targetDir, "Manga B_1.cbz"), destination)
		assertEquals(1, destination.length())
	}

	@Test
	fun collision_cbzBlockedBySiblingDirectory() {
		// A directory with the same base name also reserves the name, like LocalMangaOutput does
		File(targetDir, "Manga B").mkdir()
		val manga = File(sourceDir, "Manga B.cbz").apply { writeBytes(byteArrayOf(1)) }
		val destination = LocalMangaMover.resolveDestination(manga, targetDir)
		assertEquals(File(targetDir, "Manga B_1.cbz"), destination)
	}

	@Test
	fun copyFallback_fileIsCopiedVerifiedAndSourceDeleted() {
		val content = ByteArray(1024) { it.toByte() }
		val manga = File(sourceDir, "Manga C.cbz").apply { writeBytes(content) }
		val destination = LocalMangaMover.move(manga, targetDir, rename = { _, _ -> false })
		assertEquals(File(targetDir, "Manga C.cbz"), destination)
		assertTrue(content.contentEquals(destination.readBytes()))
		assertFalse(manga.exists())
	}

	@Test
	fun copyFallback_directoryTreeIsCopiedAndSourceDeleted() {
		val manga = File(sourceDir, "Manga D").apply {
			mkdir()
			File(this, "index.json").writeText("{\"id\":1}")
			File(this, "ch1").mkdir()
			File(this, "ch1/p1.jpg").writeBytes(byteArrayOf(5, 5))
			File(this, "ch2").mkdir()
			File(this, "ch2/p1.jpg").writeBytes(byteArrayOf(6))
		}
		val destination = LocalMangaMover.move(manga, targetDir, rename = { _, _ -> false })
		assertEquals("{\"id\":1}", File(destination, "index.json").readText())
		assertEquals(2, File(destination, "ch1/p1.jpg").length())
		assertEquals(1, File(destination, "ch2/p1.jpg").length())
		assertFalse(manga.exists())
	}

	@Test
	fun alreadyInTarget_isDetected() {
		val inside = File(targetDir, "Manga E").apply { mkdir() }
		val outside = File(sourceDir, "Manga E").apply { mkdir() }
		assertTrue(LocalMangaMover.isInDirectory(inside, targetDir))
		assertFalse(LocalMangaMover.isInDirectory(outside, targetDir))
	}
}
