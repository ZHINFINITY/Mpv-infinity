#!/usr/bin/env python3
"""Regression checks for the ASS style-override soft re-init patch."""
import argparse
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

import patch_subtitle_soft_reinit as PATCHER  # noqa: E402

M_OPTION = """#define UPDATE_SUB_HARD         (UINT64_C(1) << 13)  // subtitle opts. that need full reinit
#define UPDATE_VIDEO            (UINT64_C(1) << 15)  // force redraw if needed
"""

OPTIONS = """        {"sub-ass-override", OPT_CHOICE(ass_style_override[0],
            {"no", ASS_STYLE_OVERRIDE_NONE},
            {"yes", ASS_STYLE_OVERRIDE_YES},
            {"scale", ASS_STYLE_OVERRIDE_SCALE},
            {"force", ASS_STYLE_OVERRIDE_FORCE},
            {"strip", ASS_STYLE_OVERRIDE_STRIP}),
            .flags = UPDATE_SUB_HARD},
        {"secondary-sub-ass-override", OPT_CHOICE(ass_style_override[1],
            {"no", ASS_STYLE_OVERRIDE_NONE},
            {"yes", ASS_STYLE_OVERRIDE_YES},
            {"scale", ASS_STYLE_OVERRIDE_SCALE},
            {"force", ASS_STYLE_OVERRIDE_FORCE},
            {"strip", ASS_STYLE_OVERRIDE_STRIP}),
            .flags = UPDATE_SUB_HARD},
"""

SD_ASS = """struct sd_ass_priv {
    struct ass_track *ass_track;
    struct ass_track *shadow_track; // for --sub-ass=no rendering
    bool active_event_cache_valid;
    bool is_converted;
};

static void assobjects_init(struct sd *sd)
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
    ctx->shadow_track = ass_new_track(ctx->ass_library);
    enable_output(sd, true);
    ass_set_cache_limits(ctx->ass_renderer, sd->opts->sub_glyph_limit, sd->opts->sub_bitmap_max_size);
}

static int control(struct sd *sd, enum sd_ctrl cmd, void *arg)
{
    switch (cmd) {
    case SD_CTRL_UPDATE_OPTS: {
        uint64_t flags = *(uint64_t *)arg;
        if (flags & UPDATE_SUB_HARD) {
            // ass_track will be recreated, so clear duplicate cache
            ctx->clear_once = true;
            reset(sd);
            assobjects_destroy(sd);
            assobjects_init(sd);
        }
        ctx->ass_configured = false; // ass always needs to be reconfigured
        return CONTROL_OK;
    }
    }
}
"""

COMMAND = """void mp_option_run_callback(struct MPContext *mpctx, struct mp_option_callback *callback)
{
    if (flags & (UPDATE_OSD | UPDATE_SUB_FILT | UPDATE_SUB_HARD)) {
        for (int n = 0; n < num_ptracks[STREAM_SUB]; n++) {
            struct track *track = mpctx->current_track[n][STREAM_SUB];
            struct dec_sub *sub = track ? track->d_sub : NULL;
            if (sub) {
                int ret = sub_control(sub, SD_CTRL_UPDATE_OPTS, &flags);
                if (ret == CONTROL_OK && flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD)) {
                    sub_redecode_cached_packets(sub);
                }
            }
        }
    }
}
"""

NEW_SD_ASS = """struct sd_ass_priv {
    struct ass_track *ass_track;
    struct ass_track *shadow_track;
    bool active_event_cache_valid;
    bool is_converted;
};

static void ass_tracks_init(struct sd *sd)
{
    struct sd_ass_priv *ctx = sd->priv;
    struct mp_subtitle_opts *opts = sd->opts;
    struct mp_subtitle_shared_opts *shared_opts = sd->shared_opts;
    mp_ass_add_default_styles(sd, ctx->ass_track, opts, shared_opts);
}

static int control(struct sd *sd, enum sd_ctrl cmd, void *arg)
{
    struct sd_ass_priv *ctx = sd->priv;
    switch (cmd) {
    case SD_CTRL_UPDATE_OPTS: {
        uint64_t flags = *(uint64_t *)arg;
        if (flags & UPDATE_SUB_FILT) {
            filters_destroy(sd);
            filters_init(sd);
        }
        if (flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE)) {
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
        ctx->ass_configured = false; // ass always needs to be reconfigured
        return CONTROL_OK;
    }
    }
}
"""

NEW_DEC_SUB = """int sub_control(struct dec_sub *sub, enum sd_ctrl cmd, void *arg)
{
    switch (cmd) {
    case SD_CTRL_UPDATE_OPTS: {
        uint64_t flags = *(uint64_t *)arg;
        if (sub->sd->driver != &sd_ass)
            flags &= ~UPDATE_SUB_ASS_STYLE;
        if (flags & (UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE))
            sub->preload_attempted = false;
        if (flags && sub->sd->driver->control)
            r = sub->sd->driver->control(sub->sd, cmd, &flags);
        // Replay the active cue before the renderer can see an empty track.
        if (r == CONTROL_OK &&
            (flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE)))
            redecode_cached_packets(sub);
        break;
    }
    }
}
"""

FILES = {
    "options/m_option.h": M_OPTION,
    "options/options.c": OPTIONS,
    "sub/sd_ass.c": SD_ASS,
    "player/command.c": COMMAND,
}


def check(condition: bool, message: str, failures: list[str]) -> None:
    if not condition:
        failures.append(message)


def write_tree(root: Path, overrides: dict[str, str] | None = None) -> None:
    for rel, text in FILES.items():
        path = root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text((overrides or {}).get(rel, text), encoding="utf-8")


def read_tree(root: Path) -> tuple[str, str, str, str]:
    return tuple((root / rel).read_text(encoding="utf-8") for rel in FILES)  # type: ignore[return-value]


def apply_to(overrides: dict[str, str] | None = None) -> tuple[tuple[str, str, str, str], bool]:
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        write_tree(root, overrides)
        changed = PATCHER.apply_patch(root)
        return read_tree(root), changed


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--mpv-dir", type=Path,
                        help="optional pinned MPV source to patch a copy of")
    parser.parse_args()

    failures: list[str] = []

    (m_option, options, sd_ass, command), changed = apply_to()
    check(changed, "first apply must report a change", failures)
    check(
        "#define UPDATE_SUB_SOFT         (UINT64_C(1) << 14)" in m_option,
        "soft update flag missing from options/m_option.h",
        failures,
    )
    check("(UINT64_C(1) << 14)" not in M_OPTION, "fixture already holds the soft flag bit", failures)
    check(
        options.count(".flags = UPDATE_SUB_SOFT") == 2 and ".flags = UPDATE_SUB_HARD" not in options,
        "the two override options must move to the soft flag together",
        failures,
    )
    check(
        "static void assobjects_init_tracks(struct sd *sd)" in sd_ass,
        "track-only initialiser missing",
        failures,
    )
    check(
        sd_ass.index("static void assobjects_init_tracks(struct sd *sd)")
        < sd_ass.index("static void assobjects_init(struct sd *sd)"),
        "the track-only initialiser must be defined before it is called",
        failures,
    )
    check(
        "    ctx->ass_library = mp_ass_init(sd->global, sd->opts->sub_style, sd->log);"
        in sd_ass.split("static void assobjects_init(struct sd *sd)")[1].split("static int control")[0],
        "the full initialiser must keep creating the library",
        failures,
    )
    check(
        "assobjects_init_tracks(sd);" in sd_ass.split("static void assobjects_init(struct sd *sd)")[1],
        "the full initialiser must build the tracks through the shared helper",
        failures,
    )
    check(
        "assobjects_destroy(sd);" in sd_ass and "assobjects_init(sd);" in sd_ass,
        "the hard path must keep its full tear-down",
        failures,
    )
    soft = sd_ass.split("if (flags & UPDATE_SUB_SOFT) {")[1].split("}")[0]
    check("assobjects_destroy" not in soft, "the soft path must not destroy the ASS library", failures)
    for forbidden in ("ass_free_track(", "assobjects_init_tracks(sd);", "reset(sd);"):
        check(forbidden not in soft, f"the soft path must keep the parsed track: {forbidden}", failures)
    check(
        "active_event_cache_valid = false;" in soft,
        "the soft path must invalidate the active event cache so the cue is redrawn",
        failures,
    )
    check(
        "assobjects_refresh_style(sd);" in soft,
        "the soft path must re-apply the init-time style state to the retained track",
        failures,
    )
    check(
        "static void assobjects_refresh_style(struct sd *sd)" in sd_ass
        and sd_ass.index("static void assobjects_refresh_style(struct sd *sd)")
        < sd_ass.index("static int control"),
        "the style refresh helper must be defined before it is used",
        failures,
    )
    refresh = sd_ass.split("static void assobjects_refresh_style(struct sd *sd)")[1].split("\n}\n")[0]
    check(
        "ass_set_style_overrides(ctx->ass_library" in refresh,
        "the refresh must install (or clear) the override list on the retained library",
        failures,
    )
    check(
        "ass_read_styles(ctx->ass_track" in refresh
        and "ass_process_force_style(ctx->ass_track)" in refresh,
        "the refresh must apply --sub-ass-styles and --ass-style-overrides to the retained track",
        failures,
    )
    check(
        "bool soft_styles_applied;" in sd_ass,
        "the refresh needs a per-track flag so the styles file is read only once",
        failures,
    )
    check(
        "if (ret == CONTROL_OK && flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD)) {" in command
        and command.count("UPDATE_SUB_SOFT") == 1,
        "player/command.c must redraw for the soft flag but must not replay the cached packets",
        failures,
    )

    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        write_tree(root)
        first = PATCHER.apply_patch(root)
        after_first = read_tree(root)
        second = PATCHER.apply_patch(root)
        check(first and not second, "a second apply on the same tree must report no change", failures)
        check(read_tree(root) == after_first, "a second apply must not rewrite the files", failures)

    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        write_tree(root, {"sub/sd_ass.c": SD_ASS.replace(
            "        if (flags & UPDATE_SUB_HARD) {",
            "        if (flags & UPDATE_SUB_HARD_OLD) {",
        )})
        try:
            PATCHER.apply_patch(root)
        except ValueError:
            pass
        else:
            failures.append("missing anchor must raise ValueError")

    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        write_tree(root, {
            "options/options.c": OPTIONS.replace(
                ".flags = UPDATE_SUB_HARD", ".flags = UPDATE_SUB_ASS_STYLE",
            ),
            "sub/sd_ass.c": NEW_SD_ASS,
        })
        (root / "sub/dec_sub.c").write_text(NEW_DEC_SUB, encoding="utf-8")
        changed = PATCHER.apply_patch(root)
        check(changed, "new mpv UPDATE_SUB_ASS_STYLE tree must be patched", failures)
        sd_ass = (root / "sub/sd_ass.c").read_text(encoding="utf-8")
        dec_sub = (root / "sub/dec_sub.c").read_text(encoding="utf-8")
        check(PATCHER.MARKER in sd_ass and PATCHER.MARKER in dec_sub,
              "new mpv patch marker missing", failures)
        new_soft = sd_ass.split("else if (flags & UPDATE_SUB_ASS_STYLE) {")[1].split(
            "ctx->ass_configured = false;")[0]
        check("assobjects_refresh_style(sd);" in new_soft,
              "new mpv soft path must refresh style on the retained track", failures)
        check("ctx->active_event_cache_valid = false;" in new_soft,
              "new mpv soft path must invalidate the active cue cache", failures)
        check("ass_tracks_destroy" not in new_soft and "ass_tracks_init" not in new_soft,
              "new mpv soft path must not rebuild ASS tracks", failures)
        check("if (flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD)) {" in sd_ass,
              "new mpv soft path must not reset/flush the subtitle state", failures)
        check("(flags & (UPDATE_SUB_FILT | UPDATE_SUB_HARD)))\n            redecode_cached_packets(sub);" in dec_sub,
              "new mpv soft path must not replay cached subtitle packets", failures)
        check("UPDATE_SUB_FILT | UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE" not in dec_sub,
              "new mpv redecode still includes UPDATE_SUB_ASS_STYLE", failures)
        check("if (flags & UPDATE_SUB_HARD)\n            sub->preload_attempted = false;" in dec_sub,
              "new mpv soft path must keep preload completion", failures)
        check("UPDATE_SUB_HARD | UPDATE_SUB_ASS_STYLE" not in dec_sub,
              "new mpv preload reset still includes UPDATE_SUB_ASS_STYLE", failures)
        before = (sd_ass, dec_sub)
        second = PATCHER.apply_patch(root)
        check(not second, "a second new-mpv apply must report no change", failures)
        check(((root / "sub/sd_ass.c").read_text(encoding="utf-8"),
               (root / "sub/dec_sub.c").read_text(encoding="utf-8")) == before,
              "a second new-mpv apply must not rewrite the files", failures)

        # A bad dec_sub anchor must not leave a half-patched tree.
        with tempfile.TemporaryDirectory() as bad_tmp:
            bad_root = Path(bad_tmp)
            write_tree(bad_root, {
                "options/options.c": OPTIONS.replace(
                    ".flags = UPDATE_SUB_HARD", ".flags = UPDATE_SUB_ASS_STYLE",
                ),
                "sub/sd_ass.c": NEW_SD_ASS,
            })
            bad_dec = NEW_DEC_SUB.replace("Replay the active cue before", "Changed comment")
            (bad_root / "sub/dec_sub.c").write_text(bad_dec, encoding="utf-8")
            bad_before = ((bad_root / "sub/sd_ass.c").read_text(encoding="utf-8"), bad_dec)
            try:
                PATCHER.apply_patch(bad_root)
            except ValueError:
                pass
            else:
                failures.append("bad dec_sub anchor must raise ValueError")
            check(((bad_root / "sub/sd_ass.c").read_text(encoding="utf-8"),
                   (bad_root / "sub/dec_sub.c").read_text(encoding="utf-8")) == bad_before,
                  "bad dec_sub anchor must leave both files unchanged", failures)

        # A partial tree (only one file patched) must fail, not report already present.
        with tempfile.TemporaryDirectory() as partial_tmp:
            partial_root = Path(partial_tmp)
            write_tree(partial_root, {
                "options/options.c": OPTIONS.replace(
                    ".flags = UPDATE_SUB_HARD", ".flags = UPDATE_SUB_ASS_STYLE",
                ),
                "sub/sd_ass.c": sd_ass,
            })
            (partial_root / "sub/dec_sub.c").write_text(NEW_DEC_SUB, encoding="utf-8")
            try:
                PATCHER.apply_patch(partial_root)
            except ValueError:
                pass
            else:
                failures.append("partial new-mpv patch must raise ValueError")
            check((partial_root / "sub/dec_sub.c").read_text(encoding="utf-8") == NEW_DEC_SUB,
                  "partial new-mpv patch must not rewrite the unpatched file", failures)

        # A tree patched by fe599574 has the marker in both files but still uses the
        # old preload reset anchor; rerunning must install the missing preload guard.
        with tempfile.TemporaryDirectory() as legacy_tmp:
            legacy_root = Path(legacy_tmp)
            legacy_dec = dec_sub.replace(
                PATCHER.NEW_PRELOAD_PATCH, PATCHER.NEW_PRELOAD_ANCHOR
            )
            check(legacy_dec != dec_sub, "legacy fixture must remove the preload guard", failures)
            write_tree(legacy_root, {
                "options/options.c": OPTIONS.replace(
                    ".flags = UPDATE_SUB_HARD", ".flags = UPDATE_SUB_ASS_STYLE",
                ),
                "sub/sd_ass.c": sd_ass,
            })
            (legacy_root / "sub/dec_sub.c").write_text(legacy_dec, encoding="utf-8")
            legacy_changed = PATCHER.apply_patch(legacy_root)
            check(legacy_changed, "legacy new-mpv tree must add the preload guard", failures)
            check(
                (legacy_root / "sub/dec_sub.c").read_text(encoding="utf-8") == dec_sub,
                "legacy new-mpv tree must end with the current dec_sub.c",
                failures,
            )
            check(
                PATCHER.NEW_PRELOAD_PATCH
                in (legacy_root / "sub/dec_sub.c").read_text(encoding="utf-8"),
                "legacy new-mpv tree must keep the softened preload guard",
                failures,
            )

    prepare = (ROOT / "scripts/prepare-mpvflow.py").read_text(encoding="utf-8")
    check(
        "from patch_subtitle_soft_reinit import apply_patch as apply_subtitle_soft_reinit_patch"
        in prepare,
        "prepare-mpvflow.py does not import the soft re-init patch",
        failures,
    )
    check(
        "apply_subtitle_soft_reinit_patch(mpv_dir)" in prepare,
        "prepare-mpvflow.py never applies the soft re-init patch",
        failures,
    )
    check(
        "Mpv-infinity ASS style-override soft re-init failed" in prepare,
        "prepare-mpvflow.py must fail instead of continuing after an incomplete patch",
        failures,
    )

    if failures:
        for failure in failures:
            print(f"FAIL: {failure}", file=sys.stderr)
        raise SystemExit(1)
    print("ASS style-override soft re-init patch checks passed")


if __name__ == "__main__":
    main()
