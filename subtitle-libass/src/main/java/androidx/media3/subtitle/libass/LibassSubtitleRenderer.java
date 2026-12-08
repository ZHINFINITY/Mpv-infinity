package androidx.media3.subtitle.libass;

import android.util.Log;
import android.util.Size;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;

/**
 * Libass-backed compositor for any number of simultaneously enabled ASS/SSA tracks.
 *
 * <p>The caller owns the returned RGBA frame and may copy it into a transparent Android bitmap.
 * Track order is insertion order, allowing callers to establish deterministic MPV-style layers.
 */
public final class LibassSubtitleRenderer implements AutoCloseable {
  private static final String TAG = "Media3Libass";
  private final Map<String, Integer> tracks = new LinkedHashMap<>();
  private final Map<String, byte[]> trackData = new LinkedHashMap<>();
  private final Map<String, List<Sample>> trackSamples = new LinkedHashMap<>();
  private final Map<String, Boolean> trackEnabled = new LinkedHashMap<>();
  private int styleFieldMask;
  private volatile Size size;
  /** Serialises surface rendering against close(); style updates deliberately never wait on it. */
  private final Object renderLock = new Object();

  /** A sample as it was handed to libass, kept so a track can be rebuilt without losing events. */
  private static final class Sample {
    private final byte[] data;
    private final long timestampUs;
    private final long durationUs;

    Sample(byte[] data, long timestampUs, long durationUs) {
      this.data = data;
      this.timestampUs = timestampUs;
      this.durationUs = durationUs;
    }
  }
  private volatile long nativeHandle;
  private byte[] frame;

  /** Dimensions and reusable RGBA buffer captured together by one renderer-locked operation. */
  public static final class RenderedFrameSnapshot {
    @Nullable private final byte[] rgba;
    private final Size size;

    private RenderedFrameSnapshot(@Nullable byte[] rgba, Size size) {
      this.rgba = rgba;
      this.size = size;
    }

    @Nullable public byte[] getRgba() { return rgba; }
    public Size getSize() { return size; }
  }

  public LibassSubtitleRenderer(int width, int height, @Nullable String fontsDirectory) {
    if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid renderer dimensions");
    size = new Size(width, height);
    nativeHandle = LibassNative.nativeCreate(width, height, fontsDirectory);
    if (nativeHandle == 0) throw new IllegalStateException("Unable to initialize native libass");
    frame = new byte[width * height * 4];
    Log.i(TAG, "initialized size=" + width + "x" + height + " native=true");
  }

  public synchronized void setSize(int width, int height) {
    checkOpen();
    if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid renderer dimensions");
    Size currentSize = size;
    if (currentSize.getWidth() == width && currentSize.getHeight() == height) return;
    if (!LibassNative.nativeSetSize(nativeHandle, width, height)) {
      throw new IllegalStateException("Unable to resize native libass renderer");
    }
    size = new Size(width, height);
    frame = new byte[width * height * 4];
    Log.i(TAG, "resized size=" + width + "x" + height);
  }

  public synchronized boolean addTrack(String id, byte[] assData) {
    checkOpen();
    if (id == null || id.isEmpty() || assData == null || assData.length == 0) {
      throw new IllegalArgumentException("Track id and ASS data are required");
    }
    Integer old = tracks.remove(id);
    trackData.remove(id);
    trackSamples.remove(id);
    trackEnabled.remove(id);
    if (old != null) LibassNative.nativeRemoveTrack(nativeHandle, old);
    int nativeId = LibassNative.nativeAddTrack(nativeHandle, assData);
    if (nativeId < 0) {
      Log.e(TAG, "track_add_failed id=" + id + " bytes=" + assData.length);
      return false;
    }
    tracks.put(id, nativeId);
    trackData.put(id, assData.clone());
    Log.i(TAG, "track_added id=" + id + " nativeId=" + nativeId + " count=" + tracks.size());
    return true;
  }

  /**
   * Applies subtitle-sheet values to libass; native re-applies them to all live tracks. Only the
   * fields named by {@code fieldMask} are forced, so a setting the user never changed leaves the
   * ASS script its own font, colours, size and border.
   */
  public synchronized boolean setStyle(String fontName, int fontSize, int primaryColor,
      int outlineColor, int backgroundColor, int borderSize, boolean bold, boolean italic,
      int fieldMask) {
    checkOpen();
    long startedAtNs = System.nanoTime();
    boolean applied = LibassNative.nativeSetStyle(nativeHandle, fontName, fontSize, primaryColor,
        outlineColor, backgroundColor, borderSize, bold, italic, fieldMask);
    if (!applied) return false;
    // A field that stops being forced is un-forced by the native side, which restores the styles it
    // captured when the track was parsed: one pass over the styles, no re-parse and no sample
    // replay. Rebuilding here instead is what stalled the picture for seconds on every override
    // toggle, on tracks whose sample list had grown with the movie.
    styleFieldMask = fieldMask;
    long elapsedMs = (System.nanoTime() - startedAtNs) / 1_000_000L;
    if (elapsedMs >= 50) {
      Log.i(TAG, "setStyle mask=" + fieldMask + " took " + elapsedMs + "ms");
    }
    return true;
  }

  /** Registers an attached or application-provided font with libass. */
  public synchronized boolean addFont(String fontName, byte[] fontData) {
    checkOpen();
    if (fontName == null || fontName.isEmpty() || fontData == null || fontData.length == 0) return false;
    return LibassNative.nativeAddFont(nativeHandle, fontName, fontData);
  }

  public synchronized boolean appendEvent(String id, byte[] eventData, long timestampUs, long durationUs) {
    checkOpen();
    if (id == null || id.isEmpty() || eventData == null || eventData.length == 0) return false;
    Integer nativeId = tracks.get(id);
    eventData = ensureCanonicalAssLayer(eventData);
    boolean appended = nativeId != null
        && LibassNative.nativeAppendEvent(nativeHandle, nativeId, eventData, timestampUs, durationUs);
    if (!appended) {
      Log.e(TAG, "event_append_failed id=" + id + " bytes=" + eventData.length);
    } else if (trackData.containsKey(id)) {
      List<Sample> samples = trackSamples.get(id);
      if (samples == null) {
        samples = new ArrayList<>();
        trackSamples.put(id, samples);
      }
      samples.add(new Sample(eventData, timestampUs, durationUs));
    }
    return appended;
  }

  /** Rebuilds every live track from its document and replays the samples seen so far. */
  private void rebuildTracks() {
    for (Map.Entry<String, Integer> entry : new ArrayList<>(tracks.entrySet())) {
      String id = entry.getKey();
      byte[] document = trackData.get(id);
      if (document == null) continue;
      // Create the replacement before removing the old track: a parse failure then keeps the
      // previous track alive instead of leaving the subtitle stream with nothing to render.
      int nativeId = LibassNative.nativeAddTrack(nativeHandle, document);
      if (nativeId < 0) {
        Log.e(TAG, "track_rebuild_failed id=" + id);
        continue;
      }
      LibassNative.nativeRemoveTrack(nativeHandle, entry.getValue());
      tracks.put(id, nativeId);
      List<Sample> samples = trackSamples.get(id);
      if (samples != null) {
        for (Sample sample : samples) {
          LibassNative.nativeAppendEvent(nativeHandle, nativeId, sample.data,
              sample.timestampUs, sample.durationUs);
        }
      }
      if (Boolean.FALSE.equals(trackEnabled.get(id))) {
        LibassNative.nativeSetTrackEnabled(nativeHandle, nativeId, false);
      }
      Log.i(TAG, "track_rebuilt id=" + id + " nativeId=" + nativeId
          + " samples=" + (samples == null ? 0 : samples.size()));
    }
  }

  /** Ensures libass receives Dialogue: Layer,Start,End,Style,... rather than Start,End,Style,... . */
  private static byte[] ensureCanonicalAssLayer(byte[] eventData) {
    String text = new String(eventData, StandardCharsets.UTF_8).replace("\u0000", "").trim();
    if (text.isEmpty()) return eventData;
    StringBuilder result = new StringBuilder(text.length() + 3);
    for (String line : text.split("\\r?\\n")) {
      String value = line.trim();
      if (value.regionMatches(true, 0, "Dialogue:", 0, 9)
          || value.regionMatches(true, 0, "Comment:", 0, 8)) {
        int colon = value.indexOf(':');
        String body = value.substring(colon + 1).trim();
        String[] fields = body.split(",", -1);
        boolean canonical = fields.length >= 3 && isInteger(fields[0])
            && looksLikeAssTime(fields[1]) && looksLikeAssTime(fields[2]);
        if (canonical) {
          value = "Dialogue: " + body;
        } else if (fields.length >= 3 && looksLikeAssTime(fields[0]) && looksLikeAssTime(fields[1])) {
          value = "Dialogue: 0," + body;
        }
      }
      if (value.isEmpty()) continue;
      if (result.length() > 0) result.append('\n');
      result.append(value);
    }
    return result.toString().getBytes(StandardCharsets.UTF_8);
  }

  private static boolean looksLikeAssTime(String value) {
    String[] parts = value.trim().split(":");
    return (parts.length == 3 || parts.length == 4)
        && parts[0].matches("\\d+") && parts[1].matches("\\d+")
        && parts[2].matches("\\d+(\\.\\d+)?");
  }

  private static boolean isInteger(String value) {
    String text = value.trim();
    if (text.isEmpty()) return false;
    int start = text.charAt(0) == '-' ? 1 : 0;
    if (start == text.length()) return false;
    for (int i = start; i < text.length(); i++) {
      if (!Character.isDigit(text.charAt(i))) return false;
    }
    return true;
  }

  public synchronized boolean removeTrack(String id) {
    checkOpen();
    Integer nativeId = tracks.remove(id);
    trackData.remove(id);
    trackSamples.remove(id);
    trackEnabled.remove(id);
    boolean removed = nativeId != null && LibassNative.nativeRemoveTrack(nativeHandle, nativeId);
    Log.i(TAG, "track_removed id=" + id + " removed=" + removed + " count=" + tracks.size());
    return removed;
  }

  public synchronized boolean setTrackEnabled(String id, boolean enabled) {
    checkOpen();
    Integer nativeId = tracks.get(id);
    trackEnabled.put(id, enabled);
    boolean changed = nativeId != null && LibassNative.nativeSetTrackEnabled(nativeHandle, nativeId, enabled);
    Log.i(TAG, "track_enabled id=" + id + " enabled=" + enabled + " changed=" + changed);
    return changed;
  }

  public synchronized byte[] render(long positionUs) {
    checkOpen();
    boolean rendered = LibassNative.nativeRenderRgba(nativeHandle, positionUs, frame);
    Log.d(TAG, "frame positionUs=" + positionUs + " tracks=" + tracks.size() + " rendered=" + rendered);
    return rendered ? frame : null;
  }

  /** Returns a frame and its dimensions from the same renderer-locked instant. */
  public synchronized RenderedFrameSnapshot renderFrame(long positionUs) {
    return new RenderedFrameSnapshot(render(positionUs), size);
  }

  public synchronized void setSurface(@Nullable android.view.Surface surface) {
    checkOpen();
    LibassNative.nativeSetSurface(nativeHandle, surface);
  }

  /**
   * Renders into the surface. Deliberately not synchronized on this renderer: the native blit can
   * block behind a stalled consumer, and a style update (one per slider tick) must not wait for a
   * whole frame. Native rasterisation and this call still exclude each other in libass_jni.cpp.
   */
  public boolean renderSurface(long positionUs) {
    synchronized (renderLock) {
      long handle = nativeHandle;
      if (handle == 0) return false;
      return LibassNative.nativeRenderSurface(handle, positionUs);
    }
  }

  /** Lock-free dimension snapshot; renderSurface no longer holds this object's monitor. */
  public Size getSize() { return size; }
  public int getWidth() { return size.getWidth(); }
  public int getHeight() { return size.getHeight(); }
  public synchronized int getTrackCount() { return tracks.size(); }
  public synchronized Map<String, Integer> getTrackIds() { return Collections.unmodifiableMap(new LinkedHashMap<>(tracks)); }

  @Override
  public void close() {
    synchronized (renderLock) {
      synchronized (this) {
        if (nativeHandle != 0) {
          LibassNative.nativeRelease(nativeHandle);
          nativeHandle = 0;
          tracks.clear();
          trackData.clear();
          trackSamples.clear();
          trackEnabled.clear();
          frame = null;
          Log.i(TAG, "released");
        }
      }
    }
  }

  private void checkOpen() {
    if (nativeHandle == 0) throw new IllegalStateException("Renderer is closed");
  }
}
