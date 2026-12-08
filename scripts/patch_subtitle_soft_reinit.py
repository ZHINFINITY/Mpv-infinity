#!/usr/bin/env python3
"""Make an ASS style-override change rebuild only the subtitle track.

mpv marks `sub-ass-override` and `secondary-sub-ass-override` as `UPDATE_SUB_HARD`, so writing one
while a file plays runs `assobjects_destroy()`/`assobjects_init()` in `sub/sd_ass.c`: the ASS library
and renderer are thrown away and rebuilt, `mp_ass_configure_fonts()` re-runs the fontconfig setup,
every embedded font of the track is extracted again, and `sub_redecode_cached_packets()` replays the
cached events. On a phone that tears the video decoder down for the length of the rebuild, so the
picture freezes on the previous cue for up to a second whenever the override switch is flipped.

Both values only change how `mp_ass_add_default_styles()` treats a track, so the library, renderer
and font provider can survive: this patch gives the two options a lighter `UPDATE_SUB_SOFT` flag
that frees and rebuilds the two ASS tracks alone, leaving the expensive state in place.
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
"""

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
            // Only the ASS style override changed: rebuild the tracks, keep the library and fonts.
            ctx->clear_once = true;
            reset(sd);
            ass_free_track(ctx->ass_track);
            ass_free_track(ctx->shadow_track);
            ctx->ass_track = NULL;
            ctx->shadow_track = NULL;
            assobjects_init_tracks(sd);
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

REDECODE_PATCH = (
    "                if (ret == CONTROL_OK &&\n"
    "                    flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD | UPDATE_SUB_SOFT)) {\n"
)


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
    patched = _replace_once(source, TRACK_INIT_ANCHOR, TRACK_INIT_PATCH, "ASS object init")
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
    patched = _replace_once(patched, REDECODE_ANCHOR, REDECODE_PATCH, "subtitle redecode")
    path.write_text(patched, encoding="utf-8")


def apply_patch(mpv_dir: Path) -> bool:
    """Patch the pinned mpv tree in place; returns True when this call changed it."""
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
