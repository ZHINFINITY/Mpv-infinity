#!/usr/bin/env python3
"""Make an ASS style-override change reconfigure the renderer only.

mpv marks `sub-ass-override` and `secondary-sub-ass-override` as `UPDATE_SUB_HARD`, so writing one
while a file plays runs `assobjects_destroy()`/`assobjects_init()` in `sub/sd_ass.c`: the ASS library
and renderer are thrown away and rebuilt, `mp_ass_configure_fonts()` re-runs the fontconfig setup,
every embedded font of the track is extracted again, and `sub_redecode_cached_packets()` replays the
cached events. On a phone that tears the video decoder down for the length of the rebuild, so the
picture freezes on the previous cue for up to a second whenever the override switch is flipped.

Both options only steer the selective style override that `configure_ass()` hands to libass at draw
time, so nothing has to be rebuilt at all: this patch gives the two options an `UPDATE_SUB_SOFT`
flag that leaves the parsed track (and the cue on screen) alone and lets the next frame redraw it
with the new style. The cached packets are deliberately not replayed, or every visible cue would be
added a second time.

The style state that track init bakes into the track itself (`--ass-style-overrides` and the
`--sub-ass-styles` file) is re-applied to the retained track when the switch goes on, so turning
the override on at runtime has the same effect as starting the file with it on. Turning it off
does not un-bake a style already written into the track: the render-time override (position, scale,
margins) still switches back instantly, and a full track rebuild happens on the next hard option
change or when the file is reopened.
"""
from __future__ import annotations

import sys
from pathlib import Path

MARKER = "MPV_INFINITY_SUB_SOFT_REINIT_V1"

FLAG_ANCHOR = (
    "#define UPDATE_SUB_HARD         (UINT64_C(1) << 13)  "
    "// subtitle opts. that need full reinit\n"
)

FLAG_PATCH = FLAG_ANCHOR + (
    "/* " + MARKER + ": only the ASS tracks are rebuilt, the library and fonts stay. */\n"
    "#define UPDATE_SUB_SOFT         (UINT64_C(1) << 14)  "
    "// subtitle opts. that need a track rebuild\n"
)

OPTION_TEMPLATE = """        {{"{name}", OPT_CHOICE(ass_style_override[{order}],
            {{"no", ASS_STYLE_OVERRIDE_NONE}},
            {{"yes", ASS_STYLE_OVERRIDE_YES}},
            {{"scale", ASS_STYLE_OVERRIDE_SCALE}},
            {{"force", ASS_STYLE_OVERRIDE_FORCE}},
            {{"strip", ASS_STYLE_OVERRIDE_STRIP}}),
            .flags = UPDATE_SUB_HARD}},
"""

OPTION_PATCH_TEMPLATE = OPTION_TEMPLATE.replace(
    ".flags = UPDATE_SUB_HARD", "/* " + MARKER + " */\n            .flags = UPDATE_SUB_SOFT"
)

TRACK_INIT_ANCHOR = """static void assobjects_init(struct sd *sd)
{
    struct sd_ass_priv *ctx = sd->priv;
    struct mp_subtitle_opts *opts = sd->opts;
    struct mp_subtitle_shared_opts *shared_opts = sd->shared_opts;

    ctx->ass_library = mp_ass_init(sd->global, sd->opts->sub_style, sd->log);
    ass_set_extract_fonts(ctx->ass_library, opts->use_embedded_fonts);

    add_subtitle_fonts(sd);

    if (shared_opts->ass_style_override[sd->order])
        ass_set_style_overrides(ctx->ass_library, opts->ass_style_override_list);

    ctx->ass_track = ass_new_track(ctx->ass_library);
"""

TRACK_INIT_PATCH = """/* """ + MARKER + """: the tracks, without the library, renderer or fonts. */
static void assobjects_init_tracks(struct sd *sd)
{
    struct sd_ass_priv *ctx = sd->priv;
    struct mp_subtitle_opts *opts = sd->opts;
    struct mp_subtitle_shared_opts *shared_opts = sd->shared_opts;

    // The library outlives a style-override change, so re-set its override list here.
    ass_set_style_overrides(ctx->ass_library,
                            shared_opts->ass_style_override[sd->order]
                                ? opts->ass_style_override_list
                                : NULL);

    ctx->ass_track = ass_new_track(ctx->ass_library);
    // The rest of the original body adds the styles: remember whether the styles file goes in.
    ctx->soft_styles_applied =
        opts->ass_styles_file && shared_opts->ass_style_override[sd->order];
"""

STRUCT_ANCHOR = "    bool active_event_cache_valid;\n"

# The styles file is read *into* the track, and reading it twice would append a second copy of
# every style, so the refresh below remembers that it is already part of this track.
STRUCT_PATCH = STRUCT_ANCHOR + (
    "    bool soft_styles_applied;  /* " + MARKER + ": styles file already in the track */\n"
)

TRACK_INIT_TAIL_ANCHOR = """    enable_output(sd, true);
    ass_set_cache_limits(ctx->ass_renderer, sd->opts->sub_glyph_limit, sd->opts->sub_bitmap_max_size);
}
"""

TRACK_INIT_TAIL_PATCH = TRACK_INIT_TAIL_ANCHOR + """
static void assobjects_init(struct sd *sd)
{
    struct sd_ass_priv *ctx = sd->priv;
    struct mp_subtitle_opts *opts = sd->opts;

    ctx->ass_library = mp_ass_init(sd->global, sd->opts->sub_style, sd->log);
    ass_set_extract_fonts(ctx->ass_library, opts->use_embedded_fonts);

    add_subtitle_fonts(sd);

    assobjects_init_tracks(sd);
}

/* """ + MARKER + """: redo the init-time style writes on the retained track, events untouched. */
static void assobjects_refresh_style(struct sd *sd)
{
    struct sd_ass_priv *ctx = sd->priv;
    struct mp_subtitle_opts *opts = sd->opts;
    struct mp_subtitle_shared_opts *shared_opts = sd->shared_opts;
    bool override = shared_opts->ass_style_override[sd->order];

    // Track init installs the override list on the library only when the mode is on; do the same
    // here so switching the override on applies --ass-style-overrides to the track already parsed.
    ass_set_style_overrides(ctx->ass_library,
                            override ? opts->ass_style_override_list : NULL);
    if (!override || !ctx->ass_track)
        return;

    if (opts->ass_styles_file && !ctx->soft_styles_applied) {
        char *file = mp_get_user_path(NULL, sd->global, opts->ass_styles_file);
        ass_read_styles(ctx->ass_track, file, NULL);
        if (ctx->shadow_track)
            ass_read_styles(ctx->shadow_track, file, NULL);
        talloc_free(file);
        ctx->soft_styles_applied = true;
    }

    ass_process_force_style(ctx->ass_track);
    if (ctx->shadow_track)
        ass_process_force_style(ctx->shadow_track);
}
"""

UPDATE_OPTS_ANCHOR = """        if (flags & UPDATE_SUB_HARD) {
            // ass_track will be recreated, so clear duplicate cache
            ctx->clear_once = true;
            reset(sd);
            assobjects_destroy(sd);
            assobjects_init(sd);
        }
"""

UPDATE_OPTS_PATCH = UPDATE_OPTS_ANCHOR + """        if (flags & UPDATE_SUB_SOFT) {
            // Only the render-time style override changed: the parsed track keeps its events,
            // so the line on screen stays up, and the renderer (reconfigured below) draws it
            // with the new style on the next frame. The style state track init writes into the
            // track is re-applied here, the way a re-init would do it.
            assobjects_refresh_style(sd);
            ctx->active_event_cache_valid = false;
        }
"""

CALLBACK_ANCHOR = "    if (flags & (UPDATE_OSD | UPDATE_SUB_FILT | UPDATE_SUB_HARD)) {\n"

CALLBACK_PATCH = (
    "    /* " + MARKER + " */\n"
    "    if (flags & (UPDATE_OSD | UPDATE_SUB_FILT | UPDATE_SUB_HARD | UPDATE_SUB_SOFT)) {\n"
)

REDECODE_ANCHOR = (
    "                if (ret == CONTROL_OK && flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD)) {\n"
)

# The soft flag must not ride on the redecode: the track kept its events, so replaying the
# cached packets would add every visible cue a second time.

# --- New mpv (UPDATE_SUB_ASS_STYLE) ---
# New mpv marks the two override options UPDATE_SUB_ASS_STYLE, but its handler destroys and
# re-inits the ASS tracks and replays cached packets. Adapt it to the same style-only refresh
# the old UPDATE_SUB_SOFT patch used, so the parsed tracks, library and fonts stay.

NEW_STRUCT_PATCH = STRUCT_ANCHOR + (
    "    bool soft_styles_applied;  /* " + MARKER + ": styles file already in the track */\n"
)

NEW_TRACK_INIT_ANCHOR = (
    "    mp_ass_add_default_styles(sd, ctx->ass_track, opts, shared_opts);\n"
)

NEW_TRACK_INIT_PATCH = NEW_TRACK_INIT_ANCHOR + (
    "    /* " + MARKER + ": the styles file was read into the new track when override is on. */\n"
    "    ctx->soft_styles_applied =\n"
    "        opts->ass_styles_file && shared_opts->ass_style_override[sd->order];\n"
)

NEW_CONTROL_ANCHOR = (
    "static int control(struct sd *sd, enum sd_ctrl cmd, void *arg)\n"
    "{\n"
    "    struct sd_ass_priv *ctx = sd->priv;\n"
    "    switch (cmd) {\n"
)

NEW_REFRESH_FUNCTION = """/* """ + MARKER + """: re-apply init-time style writes to the retained track, events untouched. */
static void assobjects_refresh_style(struct sd *sd)
{
    struct sd_ass_priv *ctx = sd->priv;
    struct mp_subtitle_opts *opts = sd->opts;
    struct mp_subtitle_shared_opts *shared_opts = sd->shared_opts;
    bool override = shared_opts->ass_style_override[sd->order];

    ass_set_style_overrides(ctx->ass_library,
                            override ? opts->ass_style_override_list : NULL);
    if (!override || !ctx->ass_track)
        return;

    if (opts->ass_styles_file && !ctx->soft_styles_applied) {
        char *file = mp_get_user_path(NULL, sd->global, opts->ass_styles_file);
        ass_read_styles(ctx->ass_track, file, NULL);
        if (ctx->shadow_track)
            ass_read_styles(ctx->shadow_track, file, NULL);
        talloc_free(file);
        ctx->soft_styles_applied = true;
    }

    ass_process_force_style(ctx->ass_track);
    if (ctx->shadow_track)
        ass_process_force_style(ctx->shadow_track);
}

"""

NEW_UPDATE_OPTS_ANCHOR = """        if (flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE)) {
            ctx->clear_once = true;
            reset(sd);
        }
        bool recreate_objects = flags & UPDATE_SUB_HARD;
        if (!recreate_objects && (flags & UPDATE_SUB_ASS_STYLE)) {
            // A styles file can supply fonts when overrides are enabled.
            recreate_objects = !!sd->opts->ass_styles_file;
#ifdef LIBASS_HAS_FONT_FILE
            recreate_objects = recreate_objects || font_file_family_changed(sd);
#endif
        }
        if (recreate_objects) {
            assobjects_destroy(sd);
            assobjects_init(sd);
        } else if (flags & UPDATE_SUB_ASS_STYLE) {
            // Plaintext and ASS use different libass shaping features.
            bool recreate_renderer = ctx->ass_renderer &&
                ctx->renderer_uses_plaintext != uses_plaintext(sd);
            if (recreate_renderer)
                enable_output(sd, false);
            ass_tracks_destroy(ctx);
            ass_tracks_init(sd);
            if (recreate_renderer)
                enable_output(sd, true);
        }
"""

NEW_UPDATE_OPTS_PATCH = """        if (flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD)) {
            ctx->clear_once = true;
            reset(sd);
        }
        bool recreate_objects = flags & UPDATE_SUB_HARD;
        if (!recreate_objects && (flags & UPDATE_SUB_ASS_STYLE)) {
            // A styles file can supply fonts when overrides are enabled.
            recreate_objects = !!sd->opts->ass_styles_file;
#ifdef LIBASS_HAS_FONT_FILE
            recreate_objects = recreate_objects || font_file_family_changed(sd);
#endif
        }
        if (recreate_objects) {
            assobjects_destroy(sd);
            assobjects_init(sd);
        } else if (flags & UPDATE_SUB_ASS_STYLE) {
            /* """ + MARKER + """: keep the parsed tracks, library and fonts. */
            assobjects_refresh_style(sd);
            ctx->active_event_cache_valid = false;
            // Retained track: tell dec_sub not to invalidate preload or replay.
            *(uint64_t *)arg &= ~UPDATE_SUB_ASS_STYLE;
            // Plaintext and ASS use different libass shaping features.
            bool recreate_renderer = ctx->ass_renderer &&
                ctx->renderer_uses_plaintext != uses_plaintext(sd);
            if (recreate_renderer) {
                enable_output(sd, false);
                enable_output(sd, true);
            }
        }
"""

NEW_PRELOAD_ANCHOR = """        if (flags & (UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE))
            sub->preload_attempted = false;
"""

NEW_PRELOAD_PATCH = """        // """ + MARKER + """: a soft style update keeps the preloaded packets; do not preload again.
        if (flags & UPDATE_SUB_HARD || (flags & UPDATE_SUB_ASS_STYLE && sub->opts->ass_styles_file))
            sub->preload_attempted = false;
"""

NEW_REDECODE_ANCHOR = """        // Replay the active cue before the renderer can see an empty track.
        if (r == CONTROL_OK &&
            (flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE)))
            redecode_cached_packets(sub);
"""

NEW_REDECODE_PATCH = """        // """ + MARKER + """: the soft ASS style path keeps the events; do not replay them.
        // Replay the active cue before the renderer can see an empty track.
        if (r == CONTROL_OK &&
            (flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE)))
            redecode_cached_packets(sub);
"""


def _new_sd_ass_source(source: str) -> str:
    patched = _replace_once(source, STRUCT_ANCHOR, NEW_STRUCT_PATCH, "ASS track style state")
    patched = _replace_once(
        patched, NEW_TRACK_INIT_ANCHOR, NEW_TRACK_INIT_PATCH, "ASS track init style state"
    )
    patched = _replace_once(
        patched, NEW_CONTROL_ANCHOR, NEW_REFRESH_FUNCTION + NEW_CONTROL_ANCHOR,
        "ASS control function",
    )
    return _replace_once(
        patched, NEW_UPDATE_OPTS_ANCHOR, NEW_UPDATE_OPTS_PATCH, "subtitle option update"
    )


def _new_dec_sub_source(source: str) -> str:
    patched = _replace_once(
        source, NEW_PRELOAD_ANCHOR, NEW_PRELOAD_PATCH, "subtitle preload state"
    )
    return _replace_once(patched, NEW_REDECODE_ANCHOR, NEW_REDECODE_PATCH, "subtitle redecode")


def _apply_new_patch(mpv_dir: Path) -> bool:
    sd_path = mpv_dir / "sub/sd_ass.c"
    dec_path = mpv_dir / "sub/dec_sub.c"
    sd_source = sd_path.read_text(encoding="utf-8")
    dec_source = dec_path.read_text(encoding="utf-8")
    sd_done = MARKER in sd_source
    dec_done = MARKER in dec_source
    if sd_done and dec_done:
        if NEW_PRELOAD_PATCH in dec_source:
            return False
        dec_path.write_text(
            _replace_once(dec_source, NEW_PRELOAD_ANCHOR, NEW_PRELOAD_PATCH, "subtitle preload state"),
            encoding="utf-8",
        )
        return True
    if sd_done or dec_done:
        raise ValueError(
            "incomplete ASS style-override soft re-init patch; refusing to continue "
            f"with sd_ass.c={sd_done} dec_sub.c={dec_done}"
        )
    # Validate both files before writing any of them, so a bad anchor leaves no mixed tree.
    new_sd = _new_sd_ass_source(sd_source)
    new_dec = _new_dec_sub_source(dec_source)
    sd_path.write_text(new_sd, encoding="utf-8")
    try:
        dec_path.write_text(new_dec, encoding="utf-8")
    except OSError:
        sd_path.write_text(sd_source, encoding="utf-8")
        raise
    return True


def _replace_once(source: str, anchor: str, patch: str, label: str) -> str:
    count = source.count(anchor)
    if count != 1:
        raise ValueError(f"expected exactly one {label} anchor, found {count}")
    return source.replace(anchor, patch, 1)


def _patch_flags(mpv_dir: Path) -> None:
    header = mpv_dir / "options/m_option.h"
    source = header.read_text(encoding="utf-8")
    if MARKER in source:
        return
    header.write_text(
        _replace_once(source, FLAG_ANCHOR, FLAG_PATCH, "UPDATE_SUB_HARD flag"),
        encoding="utf-8",
    )


def _patch_options(mpv_dir: Path) -> None:
    path = mpv_dir / "options/options.c"
    source = path.read_text(encoding="utf-8")
    if MARKER in source:
        return
    for order, name in ((0, "sub-ass-override"), (1, "secondary-sub-ass-override")):
        source = _replace_once(
            source,
            OPTION_TEMPLATE.format(name=name, order=order),
            OPTION_PATCH_TEMPLATE.format(name=name, order=order),
            f"{name} option",
        )
    path.write_text(source, encoding="utf-8")


def _patch_sd_ass(mpv_dir: Path) -> None:
    path = mpv_dir / "sub/sd_ass.c"
    source = path.read_text(encoding="utf-8")
    if MARKER in source:
        return
    patched = _replace_once(source, STRUCT_ANCHOR, STRUCT_PATCH, "ASS track style state")
    patched = _replace_once(patched, TRACK_INIT_ANCHOR, TRACK_INIT_PATCH, "ASS object init")
    patched = _replace_once(
        patched, TRACK_INIT_TAIL_ANCHOR, TRACK_INIT_TAIL_PATCH, "ASS object init tail"
    )
    patched = _replace_once(patched, UPDATE_OPTS_ANCHOR, UPDATE_OPTS_PATCH, "subtitle option update")
    path.write_text(patched, encoding="utf-8")


def _patch_command(mpv_dir: Path) -> None:
    path = mpv_dir / "player/command.c"
    source = path.read_text(encoding="utf-8")
    if MARKER in source:
        return
    patched = _replace_once(source, CALLBACK_ANCHOR, CALLBACK_PATCH, "option callback")
    path.write_text(patched, encoding="utf-8")


def _upstream_has_ass_style_update(mpv_dir: Path) -> bool:
    """Newer mpv marks the override options with UPDATE_SUB_ASS_STYLE."""
    dec_sub = mpv_dir / "sub/dec_sub.c"
    options = mpv_dir / "options/options.c"
    sd_ass = mpv_dir / "sub/sd_ass.c"
    if not (dec_sub.is_file() and options.is_file() and sd_ass.is_file()):
        return False
    options_source = options.read_text(encoding="utf-8")
    sd_source = sd_ass.read_text(encoding="utf-8")
    dec_source = dec_sub.read_text(encoding="utf-8")
    return (
        options_source.count(".flags = UPDATE_SUB_ASS_STYLE") == 2
        and "UPDATE_SUB_ASS_STYLE" in sd_source
        and "static void ass_tracks_init(struct sd *sd)" in sd_source
        and "UPDATE_SUB_ASS_STYLE" in dec_source
        and "redecode_cached_packets(sub);" in dec_source
    )


def apply_patch(mpv_dir: Path) -> bool:
    """Patch the pinned mpv tree in place; returns True when this call changed it."""
    if _upstream_has_ass_style_update(mpv_dir):
        return _apply_new_patch(mpv_dir)
    sd_ass = mpv_dir / "sub/sd_ass.c"
    if MARKER in sd_ass.read_text(encoding="utf-8"):
        return False
    _patch_flags(mpv_dir)
    _patch_options(mpv_dir)
    _patch_sd_ass(mpv_dir)
    _patch_command(mpv_dir)
    return True


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: patch_subtitle_soft_reinit.py <mpv-dir>", file=sys.stderr)
        return 2
    mpv_dir = Path(sys.argv[1])
    for rel in ("options/m_option.h", "options/options.c", "sub/sd_ass.c", "player/command.c"):
        if not (mpv_dir / rel).is_file():
            print(f"missing {mpv_dir / rel}", file=sys.stderr)
            return 1
    changed = apply_patch(mpv_dir)
    print(
        "Applied ASS style-override soft re-init"
        if changed
        else "ASS style-override soft re-init already present"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
