package app.infinity.mpvz.utils.storage

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

class DirectoryEnumerationTest {
  @Test
  fun filesystemVideoCheckRunsWhenProviderReadFails() {
    assertTrue(shouldRunFilesystemVideoCheck(false, 10, providerReadSucceeded = false))
    assertTrue(shouldRunFilesystemVideoCheck(false, 0, providerReadSucceeded = true))
    assertTrue(shouldRunFilesystemVideoCheck(true, 10, providerReadSucceeded = true))
    assertFalse(shouldRunFilesystemVideoCheck(false, 10, providerReadSucceeded = true))
  }

  @Test
  fun confirmedMissingDirectoryRequiresAccessibleParent() {
    val root = Files.createTempDirectory("mpv-confirmed-missing").toFile()
    try {
      val missing = File(root, "deleted-folder")
      assertTrue(isConfirmedMissingStorageDirectory(missing))
      assertFalse(isConfirmedMissingStorageDirectory(root))
      assertFalse(
        isConfirmedMissingStorageDirectory(
          File(File(root, "missing-parent"), "deleted-folder"),
        ),
      )
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun unreadableParentDoesNotConfirmMissingDirectory() {
    val root = Files.createTempDirectory("mpv-confirmed-missing-locked").toFile()
    val parent = File(root, "locked").apply { mkdir() }
    try {
      Assume.assumeTrue("Host must support directory permissions", parent.setReadable(false))
      Assume.assumeTrue("Host must enforce directory permissions", !parent.canRead())
      assertFalse(isConfirmedMissingStorageDirectory(File(parent, "deleted-folder")))
    } finally {
      parent.setReadable(true)
      root.deleteRecursively()
    }
  }

  @Test
  fun strictEnumerationReportsPathThatCannotBeListedAsDirectory() {
    val root = Files.createTempDirectory("mpv-enumeration-file").toFile()
    try {
      val regularFile = File(root, "not-a-directory.mp4").apply { writeBytes(byteArrayOf(1)) }

      val error =
        assertThrows(IOException::class.java) {
          listDirectoryEntries(regularFile, strict = true)
        }

      assertTrue(error.message.orEmpty().contains(regularFile.absolutePath))
      assertNull(listDirectoryEntries(regularFile, strict = false))
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun strictEnumerationReportsUnreadableDirectoryWhileLegacyReturnsNull() {
    val directory = Files.createTempDirectory("mpv-enumeration-unreadable").toFile()
    try {
      Assume.assumeTrue("Host must support directory permissions", directory.setReadable(false))
      Assume.assumeTrue("Host must enforce directory permissions", directory.listFiles() == null)

      val error =
        assertThrows(IOException::class.java) {
          listDirectoryEntries(directory, strict = true)
        }

      assertTrue(error.message.orEmpty().contains(directory.absolutePath))
      assertNull(listDirectoryEntries(directory, strict = false))
    } finally {
      directory.setReadable(true)
      directory.deleteRecursively()
    }
  }

  @Test
  fun readableDirectoryEntriesAreReturnedForBothModes() {
    val directory = Files.createTempDirectory("mpv-enumeration-ok").toFile()
    try {
      val child = File(directory, "clip.mp4").apply { writeBytes(byteArrayOf(1)) }

      assertEquals(listOf(child), listDirectoryEntries(directory, strict = true))
      assertEquals(listOf(child), listDirectoryEntries(directory, strict = false))
    } finally {
      directory.deleteRecursively()
    }
  }
}
