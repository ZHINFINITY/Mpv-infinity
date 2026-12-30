// Each row carries the nonblack fraction, coverage of both wings, and highlight count.
vec4 hook() {
    float lit = 0.0, leftWing = 0.0, rightWing = 0.0, highlights = 0.0;
    for (int i = 0; i < 80; ++i) {
        float x = (float(i) + 0.5) / 80.0;
        vec3 rgb = texture2D(image0, vec2(x, uv0.y)).rgb;
        float y = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
        float a = step(0.042, y);
        lit += a;
        if (i < 20) leftWing += a;
        if (i >= 60) rightWing += a;
        highlights += step(0.11, y);
    }
    return vec4(lit / 80.0, leftWing / 20.0, rightWing / 20.0, highlights / 80.0);
}
