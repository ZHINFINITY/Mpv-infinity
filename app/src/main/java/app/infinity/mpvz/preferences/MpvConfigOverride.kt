/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.preferences

/**
 * Categories of mpv options that can be owned by mpv.conf instead of the app.
 *
 * Category checkboxes provide a convenient select-all action while each option remains independently
 * selectable. Compound app features use [MpvConfigControlledFeatures] to disable themselves when any
 * required option is ceded. Android surface, lifecycle, certificate, cookie, and app IPC options are
 * intentionally absent because the player cannot safely disable the infrastructure that owns them.
 */
enum class MpvConfigOverride(
  val preferenceKey: String,
  val optionNames: Set<String>,
) {
  RENDERER(
    preferenceKey = "renderer",
    optionNames =
      setOf(
        "profile",
        "gpu-api",
        "gpu-context",
        "vulkan-swap-mode",
      ),
  ),
  FLOW_COMPUTE(
    preferenceKey = "flow_compute",
    optionNames = setOf("mpvflow-compute-api", "mpvflow-soft-blend"),
  ),
  DECODER(
    preferenceKey = "decoder",
    optionNames =
      setOf(
        "hwdec",
        "hwdec-codecs",
        "vd-lavc-dr",
        "vd-lavc-queue",
        "vd-lavc-o",
        "deinterlace",
        "vd-lavc-film-grain",
      ),
  ),
  HDR_AND_SHADERS(
    preferenceKey = "hdr_and_shaders",
    optionNames =
      setOf(
        "target-prim",
        "target-trc",
        "target-peak",
        "target-colorspace-hint",
        "target-colorspace-hint-mode",
        "treat-srgb-as-power22",
        "target-contrast",
        "inverse-tone-mapping",
        "tone-mapping",
        "tone-mapping-visualize",
        "gamut-mapping-mode",
        "hdr-compute-peak",
        "hdr-reference-white",
        "sub-hdr-peak",
        "glsl-shaders",
        "glsl-shader-opts",
        "opengl-pbo",
        "opengl-early-flush",
        "video-scale-x",
        "video-scale-y",
      ),
  ),
  VIDEO_FILTERS(
    preferenceKey = "video_filters",
    optionNames =
      setOf(
        "vf",
        "brightness",
        "contrast",
        "saturation",
        "gamma",
        "hue",
        "sharpen",
        "deband",
        "deband-iterations",
        "deband-threshold",
        "deband-range",
        "deband-grain",
      ),
  ),
  VIDEO_GEOMETRY(
    preferenceKey = "video_geometry",
    optionNames =
      setOf(
        "keepaspect",
        "video-unscaled",
        "video-crop",
        "video-align-x",
        "video-align-y",
        "video-zoom",
        "video-pan-x",
        "video-pan-y",
        "video-aspect-override",
        "panscan",
      ),
  ),
  AUDIO_OUTPUT(
    preferenceKey = "audio_output",
    optionNames =
      setOf(
        "alang",
        "audio-display",
        "audio-delay",
        "audio-normalize-downmix",
        "volume-max",
      ),
  ),
  AUDIO_FILTERS(
    preferenceKey = "audio_filters",
    optionNames = setOf("af", "audio-channels"),
  ),
  SUBTITLE_LOADING(
    preferenceKey = "subtitle_loading",
    optionNames =
      setOf(
        "slang",
        "sub-auto",
        "sub-file-paths",
        "subs-fallback",
        "sub-fonts-dir",
        "sub-codepage",
        "embeddedfonts",
        "sub-font-provider",
      ),
  ),
  SUBTITLE_STYLE(
    preferenceKey = "subtitle_style",
    optionNames =
      setOf(
        "sub-delay",
        "sub-speed",
        "sub-font",
        "sub-font-size",
        "sub-bold",
        "sub-italic",
        "sub-justify",
        "sub-color",
        "sub-back-color",
        "sub-border-color",
        "sub-shadow-color",
        "sub-border-size",
        "sub-outline-size",
        "sub-border-style",
        "sub-shadow-offset",
        "sub-scale",
        "sub-pos",
        "sub-margin-x",
        "sub-scale-by-window",
        "sub-use-margins",
        "sub-ass-scale-with-window",
        "sub-ass-force-margins",
        "sub-ass-override",
        "sub-ass-style-overrides",
        "sub-ass-justify",
        "secondary-sub-delay",
        "secondary-sub-speed",
        "secondary-sub-scale",
        "secondary-sub-pos",
        "secondary-sub-margin-x",
        "secondary-sub-ass-override",
        "blend-subtitles",
      ),
  ),
  PLAYBACK_TIMING(
    preferenceKey = "playback_timing",
    optionNames =
      setOf(
        "speed",
        "audio-pitch-correction",
        "hr-seek",
        "hr-seek-framedrop",
        "video-sync",
        "display-fps-override",
        "framedrop",
      ),
  ),
  NETWORK_BUFFERING(
    preferenceKey = "network_buffering",
    optionNames =
      setOf(
        "hls-bitrate",
        "http-allow-redirect",
        "cache",
        "cache-pause",
        "cache-pause-wait",
        "demuxer-readahead-secs",
        "demuxer-max-bytes",
        "demuxer-lavf-o",
        "network-timeout",
        "stream-buffer-size",
        "stream-lavf-o",
      ),
  ),
  YTDLP(
    preferenceKey = "ytdlp",
    optionNames =
      setOf(
        "ytdl",
        "ytdl-path",
        "ytdl-format",
        "ytdl-raw-options",
        "script-opts-append",
      ),
  ),
  OSD(
    preferenceKey = "osd",
    optionNames =
      setOf(
        "osd-margin-x",
        "osd-margin-y",
      ),
  ),
  ;

  companion object {
    private val byPreferenceKey = entries.associateBy(MpvConfigOverride::preferenceKey)
    val allOptionNames: Set<String> = entries.flatMapTo(linkedSetOf()) { it.optionNames }

    fun resolveOptionNames(storedValues: Set<String>): Set<String> =
      storedValues.flatMapTo(linkedSetOf()) { value ->
        byPreferenceKey[value]?.optionNames ?: if (value in allOptionNames) setOf(value) else emptySet()
      }

    /**
     * Option names the user's own mpv.conf assigns a value to, so the app leaves them alone even
     * when the matching override group was not ticked. Profiles and `include` lines are skipped:
     * only top-level `option=value` / `--option=value` entries count.
     */
    fun optionNamesInConfig(content: String?): Set<String> {
      if (content.isNullOrBlank()) return emptySet()
      val owned = linkedSetOf<String>()
      // Only top-level entries count: a `[profile]` section is applied conditionally, so treating
      // its options as owned would silently disable the app's controls for most users.
      var inProfile = false
      for (rawLine in content.lineSequence()) {
        val line = rawLine.substringBefore('#').trim()
        if (line.isEmpty()) continue
        if (line.startsWith("[")) {
          // `[default]` ends the preceding profile and resumes ordinary top-level options.
          inProfile = !line.removePrefix("[").substringBefore(']').trim().equals("default", ignoreCase = true)
          continue
        }
        if (inProfile) continue
        val withoutFlags = line.removePrefix("--").trim()
        val name = withoutFlags.substringBefore('=').substringBefore(' ').trim()
        val hasValueSyntax = '=' in withoutFlags
        val value = withoutFlags.substringAfter('=', missingDelimiterValue = "").trim()
        // A bare flag such as `sub-bold` means `yes`; an empty assignment such as `include=` carries
        // no option value to respect.
        if (name.isEmpty() || (hasValueSyntax && value.isEmpty())) continue
        // Only bare negations of geometry flags are aliases. Numeric options such as
        // video-zoom do not accept a no- prefix, and negations cannot take a value.
        val option = when (withoutFlags) {
          "no-keepaspect", "no-video-unscaled" -> withoutFlags.removePrefix("no-")
          else -> name
        }
        if (option in allOptionNames) owned.add(option)
      }
      return owned
    }

    fun groupsContaining(optionNames: Set<String>): Set<MpvConfigOverride> =
      entries.filterTo(linkedSetOf()) { group -> group.optionNames.any(optionNames::contains) }
  }
}

object MpvConfigControlledFeatures {
  val HDR_OUTPUT =
    setOf(
      "gpu-api",
      "gpu-context",
      "target-colorspace-hint",
      "target-colorspace-hint-mode",
      "target-prim",
      "target-trc",
      "target-peak",
      "inverse-tone-mapping",
      "tone-mapping",
      "gamut-mapping-mode",
      "hdr-compute-peak",
      "hdr-reference-white",
      "sub-hdr-peak",
      "tone-mapping-visualize",
      "glsl-shader-opts",
      "glsl-shaders",
    )

  val ANIME4K =
    setOf(
      "gpu-api",
      "gpu-context",
      "glsl-shaders",
      "opengl-pbo",
      "opengl-early-flush",
      "vd-lavc-dr",
    )

  val AMBIENT =
    setOf(
      "glsl-shaders",
      "video-scale-x",
      "video-scale-y",
    )

  val AUDIO_TRACK_SELECTION = setOf("alang")

  val SUBTITLE_TRACK_SELECTION = setOf("slang")

  val SUBTITLE_DISCOVERY = setOf("sub-auto", "sub-file-paths", "subs-fallback")

  val VIDEO_ZOOM = setOf("video-zoom")

  val VIDEO_ASPECT = setOf("video-aspect-override", "panscan")

  val AUTO_CROP = setOf("video-crop")
  val DYNAMIC_CROP = VIDEO_ASPECT + VIDEO_ZOOM + AUTO_CROP + setOf(
    "keepaspect", "video-unscaled", "video-scale-x", "video-scale-y",
    "video-pan-x", "video-pan-y", "video-align-x", "video-align-y",
  )

  val HARDWARE_DECODER = setOf("hwdec", "gpu-api", "gpu-context", "vd-lavc-o")

  val FRAME_INTERPOLATION =
    setOf(
      "vf",
      "hwdec",
      "interpolation",
      "video-sync",
      "display-fps-override",
      "motion-interpolation",
      "mpvflow",
      "mpvflow-soft-blend",
      "mpvflow-max-dimension",
      "gpu-api",
      "gpu-context",
    )
}

/** The ownership snapshot used by the active libmpv core. */
object MpvConfigOverridePolicy {
  @Volatile
  private var overriddenOptionNames: Set<String> = emptySet()

  /** Fingerprint of the mpv.conf content the current ownership was derived from. */
  @Volatile
  private var configFingerprint: String = "none"

  /**
   * Bumped whenever [configure] runs, so Compose readers of [effectiveOptionNames] recompose when
   * a new profile/conf ownership set is installed.
   */
  private val revisionState = androidx.compose.runtime.mutableIntStateOf(0)

  val revision: Int
    get() = revisionState.intValue

  fun configure(
    storedValues: Set<String>,
    mpvConfContent: String? = null,
  ) {
    overriddenOptionNames =
      MpvConfigOverride.resolveOptionNames(storedValues) +
        MpvConfigOverride.optionNamesInConfig(mpvConfContent)
    configFingerprint = mpvConfContent?.hashCode()?.toString() ?: "none"
    revisionState.intValue++
  }

  /**
   * Ownership as the controls must see it: the names derived from the stored override selection
   * plus the names the live policy suppresses because mpv.conf assigns them.
   */
  fun effectiveOptionNames(optionNames: Set<String>): Set<String> = optionNames + overriddenOptionNames

  fun isOwnedByMpvConf(optionName: String): Boolean = optionName in overriddenOptionNames

  fun ownsAny(optionNames: Set<String>): Boolean = optionNames.any(::isOwnedByMpvConf)

  /**
   * Identity of the ownership the core was configured with. The mpv.conf content is part of it:
   * two configs with the same option names but different values must not reuse the same core.
   */
  fun configurationKey(): String =
    overriddenOptionNames.sorted().joinToString(",") + "|content=" + configFingerprint

  fun shouldSuppress(command: Array<out String>): Boolean =
    when (command.firstOrNull()) {
      "vf", "af" -> command.first().let(::isOwnedByMpvConf)
      "change-list" -> command.getOrNull(1)?.let(::isOwnedByMpvConf) == true
      "set", "set_property", "set_property_string" -> command.getOrNull(1)?.let(::isOwnedByMpvConf) == true
      else -> false
    }
}
