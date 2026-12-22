package app.infinity.mpvz.ui.player

/** Keeps a dormant or disabled Flow sink from claiming the player's output BufferQueue. */
internal object Media3FlowOutputSurfacePolicy {
  fun shouldCreateEglWindowSurface(
    sinkInitialized: Boolean,
    outputSurfaceValid: Boolean,
    disposed: Boolean,
    rendererActive: Boolean = true,
  ): Boolean = sinkInitialized && outputSurfaceValid && !disposed && rendererActive
}
