vec4 hook() {
    float inset = floor(texture2D(aux, vec2(0.25, 0.5)).r * 255.0 + 0.5) / 512.0;
    float ratio = (input_size.x / input_size.y) / (target_size.x / target_size.y);
    float sy = max(1.0 - 2.0 * inset, ratio);
    vec2 uv = (uv0 - vec2(0.5)) * vec2(sy / ratio, sy) + vec2(0.5);
    if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0))))
        return vec4(0.0, 0.0, 0.0, 1.0);
    return texture2D(image0, uv);
}
