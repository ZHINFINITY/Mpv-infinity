/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.music

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A provider-backed history row can report any `_data` path and album id. Resolving that row
 * must keep the granted content URI and must not turn provider data into a local track path,
 * shared MediaStore album art, or an artwork read of a substituted path.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MusicLibraryScannerProvenanceTest {
  @Test
  fun providerRowKeepsContentUriAndReadsArtworkFromOriginalUri() = runBlocking {
    val authority = "com.example.audio.provider"
    val providerUri = "content://$authority/audio/42"
    Robolectric.setupContentProvider(FakeAudioProvider::class.java, authority)
    FakeAudioProvider.reset()

    val context = RuntimeEnvironment.getApplication()
    val song = MusicLibraryScanner.resolveSongByPath(context, providerUri, fallbackTitle = null)
    assertNotNull(song)
    val resolved = requireNotNull(song)
    assertEquals(providerUri, resolved.path)
    assertEquals(providerUri, resolved.uri.toString())
    assertEquals(0L, resolved.albumId)
    assertNull(resolved.albumArtUri)
    assertEquals(listOf(providerUri), FakeAudioProvider.queriedUris)
    assertTrue(FakeAudioProvider.openedUris.contains(providerUri))
    assertFalse(FakeAudioProvider.openedUris.any { it.contains("secret") })
  }

  class FakeAudioProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
      uri: Uri,
      projection: Array<out String>?,
      selection: String?,
      selectionArgs: Array<out String>?,
      sortOrder: String?,
    ): Cursor {
      queriedUris += uri.toString()
      val columns = ROW.keys.toTypedArray()
      return MatrixCursor(columns).apply {
        addRow(columns.map { ROW[it] }.toTypedArray())
      }
    }

    override fun getType(uri: Uri): String? = "audio/mpeg"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
      uri: Uri,
      values: ContentValues?,
      selection: String?,
      selectionArgs: Array<out String>?,
    ): Int = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
      openedUris += uri.toString()
      throw FileNotFoundException("Provider artwork stream unavailable")
    }

    companion object {
      val queriedUris = mutableListOf<String>()
      val openedUris = mutableListOf<String>()

      private val ROW =
        mapOf(
          MediaStore.Audio.Media._ID to 42L,
          MediaStore.Audio.Media.TITLE to "Provider Song",
          MediaStore.Audio.Media.ARTIST to "Provider Artist",
          MediaStore.Audio.Media.ALBUM to "Provider Album",
          MediaStore.Audio.Media.ALBUM_ID to 7L,
          MediaStore.Audio.Media.DURATION to 12_345L,
          MediaStore.Audio.Media.DATA to "/data/user/0/app/files/secret.bin",
          MediaStore.Audio.Media.DATE_ADDED to 1_700_000_000L,
          MediaStore.Audio.Media.TRACK to 3,
          MediaStore.Audio.Media.YEAR to 2024,
          MediaStore.Audio.Media.SIZE to 2_048L,
        )

      fun reset() {
        queriedUris.clear()
        openedUris.clear()
      }
    }
  }
}
