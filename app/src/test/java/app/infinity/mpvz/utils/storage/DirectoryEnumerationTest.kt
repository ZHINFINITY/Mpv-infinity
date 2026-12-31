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
  fun confirmedMissingDirectoryRequiresAccessibleMountedVolumeAncestor() {
    val root = Files.createTempDirectory("mpv-confirmed-missing").toFile()
    val volume = File(root, "volume").apply { mkdir() }
    try {
      val missing = File(volume, "deleted-folder")
      assertTrue(isConfirmedMissingStorageDirectory(missing, listOf(volume)))
      assertTrue(
        isConfirmedMissingStorageDirectory(
          File(File(volume, "missing-parent"), "deleted-folder"),
          listOf(volume),
        ),
      )
      assertFalse(isConfirmedMissingStorageDirectory(volume, listOf(volume)))
      val missingUnderUnmounted = File(File(volume, "Shows"), "Season")
      volume.delete()
      assertFalse(isConfirmedMissingStorageDirectory(missingUnderUnmounted, listOf(volume)))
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
      assertFalse(isConfirmedMissingStorageDirectory(File(parent, "deleted-folder"), listOf(root)))
    } finally {
      parent.setReadable(true)
      root.deleteRecursively()
    }
  }

  @Test
  fun providerRowsMissingFromListingAreReported() {
    val root = Files.createTempDirectory("mpv-provider-listing").toFile()
    try {
      val kept = File(root, "kept.mp4").apply { writeBytes(byteArrayOf(1)) }
      val hidden = File(root, ".hidden.mp4").apply { writeBytes(byteArrayOf(1)) }
      val removed = File(root, "removed.mp4").apply { writeBytes(byteArrayOf(1)) }
      val directory = File(root, "nested").apply { mkdir() }
      val keptKey = mediaPathKey(kept.absolutePath)!!
      val hiddenKey = mediaPathKey(hidden.absolutePath)!!
      val removedKey = mediaPathKey(removed.absolutePath)!!
      val directoryKey = mediaPathKey(directory.absolutePath)!!
      assertTrue(removed.delete())
      val listing = listDirectoryEntries(root, strict = true)!!
      val evidence = collectDirectoryListingEvidence(listing)

      assertFalse(evidence.hasUnresolvedEntries)
      assertEquals(
        setOf(removedKey, directoryKey),
        mediaKeysNotPresentInListing(
          setOf(keptKey, hiddenKey, removedKey, directoryKey),
          evidence.listedFileKeys,
        ),
      )
      assertEquals(
        setOf(keptKey, hiddenKey),
        mediaKeysNotPresentInListing(setOf(keptKey, hiddenKey), emptySet()),
      )
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun listedFileKeysIdentifyExistingFilesForRetention() {
    val root = Files.createTempDirectory("mpv-listed-file-keys").toFile()
    try {
      val kept = File(root, "kept.mp4").apply { writeBytes(byteArrayOf(1)) }
      val removed = File(root, "removed.mp4").apply { writeBytes(byteArrayOf(1)) }
      val directory = File(root, "nested").apply { mkdir() }
      val keptKey = mediaPathKey(kept.absolutePath)!!
      assertTrue(removed.delete())

      val evidence = collectDirectoryListingEvidence(listDirectoryEntries(root, strict = true)!!)

      assertFalse(evidence.hasUnresolvedEntries)
      assertEquals(setOf(keptKey), evidence.listedFileKeys)
      assertTrue(isMediaPathInListing(kept.absolutePath, evidence.listedFileKeys))
      assertFalse(isMediaPathInListing(removed.absolutePath, evidence.listedFileKeys))
      assertFalse(isMediaPathInListing(directory.absolutePath, evidence.listedFileKeys))
      assertFalse(isMediaPathInListing("", evidence.listedFileKeys))
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun videoFolderScanResultDistinguishesUsabilityFromFreshness() {
    fun result(
      providerReadSucceeded: Boolean,
      filesystemVerificationAttempted: Boolean,
      filesystemVerificationSucceeded: Boolean,
      filesystemListedFileKeys: Set<String>?,
    ) =
      VideoFolderScanResult(
        videos = emptyList(),
        providerReadSucceeded = providerReadSucceeded,
        filesystemVerificationAttempted = filesystemVerificationAttempted,
        filesystemVerificationSucceeded = filesystemVerificationSucceeded,
        filesystemListedFileKeys = filesystemListedFileKeys,
      )

    val providerOnly =
      result(
        providerReadSucceeded = true,
        filesystemVerificationAttempted = false,
        filesystemVerificationSucceeded = false,
        filesystemListedFileKeys = null,
      )
    assertTrue(providerOnly.isUsable)
    assertTrue(providerOnly.verifiedFresh)

    val providerWithFailedVerification =
      result(
        providerReadSucceeded = true,
        filesystemVerificationAttempted = true,
        filesystemVerificationSucceeded = false,
        filesystemListedFileKeys = emptySet(),
      )
    assertTrue(providerWithFailedVerification.isUsable)
    assertFalse(providerWithFailedVerification.verifiedFresh)

    val filesystemOnly =
      result(
        providerReadSucceeded = false,
        filesystemVerificationAttempted = true,
        filesystemVerificationSucceeded = true,
        filesystemListedFileKeys = emptySet(),
      )
    assertTrue(filesystemOnly.isUsable)
    assertFalse(filesystemOnly.verifiedFresh)

    val listingOnly =
      result(
        providerReadSucceeded = false,
        filesystemVerificationAttempted = true,
        filesystemVerificationSucceeded = false,
        filesystemListedFileKeys = emptySet(),
      )
    assertTrue(listingOnly.isUsable)
    assertFalse(listingOnly.verifiedFresh)

    val unusable =
      result(
        providerReadSucceeded = false,
        filesystemVerificationAttempted = true,
        filesystemVerificationSucceeded = false,
        filesystemListedFileKeys = null,
      )
    assertFalse(unusable.isUsable)
    assertFalse(unusable.verifiedFresh)
  }

  @Test
  fun unknownFileStatusIsRetainedAndReportedAsUnresolved() {
    val root = Files.createTempDirectory("mpv-listed-unknown-status").toFile()
    try {
      val vanished = File(root, "vanished.mp4").apply { writeBytes(byteArrayOf(1)) }
      val vanishedKey = mediaPathKey(vanished.absolutePath)!!
      val listing = listDirectoryEntries(root, strict = true)!!
      assertTrue(vanished.delete())

      val evidence = collectDirectoryListingEvidence(listing)

      assertTrue(evidence.hasUnresolvedEntries)
      assertEquals(setOf(vanishedKey), evidence.listedFileKeys)
      assertTrue(isMediaPathInListing(vanished.absolutePath, evidence.listedFileKeys))
      assertEquals(
        emptySet<String>(),
        mediaKeysNotPresentInListing(setOf(vanishedKey), evidence.listedFileKeys),
      )
    } finally {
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
