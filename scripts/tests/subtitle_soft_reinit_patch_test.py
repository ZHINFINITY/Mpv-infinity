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
            "sub/sd_ass.c": SD_ASS + "\n// UPDATE_SUB_ASS_STYLE\n// ass_tracks_init(sd);\n",
        })
        (root / "sub/dec_sub.c").write_text(
            "case SD_CTRL_UPDATE_OPTS:\n"
            "    if (flags & UPDATE_SUB_ASS_STYLE)\n"
            "        redecode_cached_packets(sub);\n",
            encoding="utf-8",
        )
        before = read_tree(root)
        changed = PATCHER.apply_patch(root)
        check(not changed, "upstream UPDATE_SUB_ASS_STYLE must be accepted without patching", failures)
        check(read_tree(root) == before, "upstream tree must not be rewritten", failures)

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

    if failures:
        for failure in failures:
            print(f"FAIL: {failure}", file=sys.stderr)
        raise SystemExit(1)
    print("ASS style-override soft re-init patch checks passed")


if __name__ == "__main__":
    main()
