// Flow only. Pass 1 supplies 512 rows (coverage, left, right, highlights).
// Two RGBA8 texels hold the tracker's state and the four most recent bar sizes.
// Ping-pong storage keeps all measurements on the GPU.
uniform float hasHistory;
vec4 dcRow(float n) {
    return texture2D(aux, vec2(0.5, (n + 0.5) / 512.0));
}

// x = measured inset (-1 unknown, 0 verified full frame), y = decisive evidence.
vec2 measureBorders(float previousInset) {
    float top = -1.0, bottom = -1.0;
    for (int i = 0; i < 144; ++i) {
        float n = float(i);
        vec4 a = dcRow(n), b = dcRow(511.0 - n);
        if (top < 0.0 && (a.r > 0.041 || a.a > 0.018)) top = n;
        if (bottom < 0.0 && (b.r > 0.041 || b.a > 0.018)) bottom = n;
        if (top >= 0.0 && bottom >= 0.0) break;
    }
    vec2 unknown = vec2(-1.0, 0.0);
    if (min(top, bottom) < 0.0 || abs(top - bottom) > 4.0) return unknown;
    vec4 upper = vec4(0.0), lower = vec4(0.0);
    for (int i = 1; i <= 8; ++i) {
        upper += dcRow(top + float(i));
        lower += dcRow(511.0 - bottom - float(i));
    }
    vec4 boundary = min(upper, lower) / 8.0;
    float wing = min(boundary.g, boundary.b);
    if (boundary.r < 0.28 || wing < 0.10 || boundary.a < 0.025) return unknown;
    float edge = min(top, bottom);
    if (edge < 6.0) edge = 0.0;
    float broad = 0.0, wings = 0.0;
    vec4 area = vec4(0.0);
    for (int band = 0; band < 4; ++band) {
        vec2 peaks = vec2(0.0);
        for (int j = 0; j < 8; ++j) {
            float y = (float(band * 8 + j) + 0.5) / 32.0;
            vec4 row = dcRow(edge + (511.0 - 2.0 * edge) * y);
            area += row;
            broad += step(0.25, row.r);
            peaks = max(peaks, row.gb);
        }
        wings += step(0.25, peaks.x) + step(0.25, peaks.y);
    }
    if (wings < 6.0 || broad < 18.0 || area.r < 10.0 || area.a < 1.2 ||
        min(area.g, area.b) < 5.0) return unknown;
    bool clearEdges = boundary.r >= 0.4875 && wing >= 0.2 && boundary.a >= 0.125;
    bool strong = clearEdges && (edge < previousInset || (broad >= 24.0 && area.a >= 3.2));
    return vec2(edge, strong ? 1.0 : 0.0);
}

vec4 hook() {
    vec4 state = vec4(0.0), known = vec4(0.0);
    if (hasHistory > 0.5) {
        state = floor(texture2D(image0, vec2(0.25, 0.5)) * 255.0 + 0.5);
        known = floor(texture2D(image0, vec2(0.75, 0.5)) * 255.0 + 0.5);
    }
    vec2 sampleInfo = measureBorders(state.r);
    float edge = sampleInfo.x;
    // state = locked inset, proposed inset, confirmations, reversal guard.
    if (edge < 0.0) {
        state.b = 0.0;
    } else if (abs(edge - state.r) <= 4.0) {
        state.a = step(0.5, state.b);
        state.b = 0.0;
    } else {
        vec4 diff = abs(known - vec4(edge));
        float target = edge;
        if (diff.r <= 4.0) target = known.r;
        else if (diff.g <= 4.0) target = known.g;
        else if (diff.b <= 4.0) target = known.b;
        else if (diff.a <= 4.0) target = known.a;
        bool familiar = target == 0.0 || any(lessThanEqual(diff, vec4(4.0)));
        bool canSwitchEarly = familiar || target < state.r;
        float required = canSwitchEarly ? 2.0 : 3.0;
        if (canSwitchEarly && sampleInfo.y > 0.5 && state.a == 0.0) required = 1.0;
        if (state.b == 0.0 || abs(target - state.g) > 4.0) {
            state.g = target;
            state.b = 1.0;
        } else {
            state.g = min(state.g, target);
            state.b += 1.0;
        }
        if (state.b >= required) {
            state.r = familiar ? target : state.g;
            if (state.r > 0.0 && state.r != known.r) {
                if (state.r == known.g) known = known.grba;
                else if (state.r == known.b) known = known.brga;
                else known = vec4(state.r, known.rgb);
            }
            state.b = 0.0;
            state.a = required == 1.0 ? 1.0 : 0.0;
        }
    }
    return (gl_FragCoord.x < 1.0 ? state : known) / 255.0;
}
