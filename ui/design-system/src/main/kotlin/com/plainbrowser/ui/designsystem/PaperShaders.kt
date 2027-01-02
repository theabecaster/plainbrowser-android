package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.SplashFold

/**
 * The splash's shaders. Those of the sheet and of its corner are the iPhone's (iOS `splashShaderSource`, `splashFoldShaderSource`) in GLSL, line for line; those
 * of the rise do what the iPhone leaves to its layers. Nothing here needs depth: what is drawn later lies on top.
 */
internal object PaperShaders {
    private const val head = "#version 300 es\nprecision highp float;\nprecision highp sampler2D;\n"

    /** Metal's sampler is clear outside the picture; that of OpenGL ES 3.0 repeats its edge. */
    private const val pictures = """
        vec4 smoothly(sampler2D picture, vec2 uv) {
            vec2 at = min(uv, 1.0 - uv) * vec2(textureSize(picture, 0)) + 0.5;
            return textureLod(picture, uv, 0.0) * clamp(min(at.x, at.y), 0.0, 1.0);
        }
        vec4 exactly(sampler2D picture, vec2 uv) {
            ivec2 size = textureSize(picture, 0), at = ivec2(floor(uv * vec2(size)));
            return all(greaterThanEqual(at, ivec2(0))) && all(lessThan(at, size)) ? texelFetch(picture, at, 0) : vec4(0.0);
        }
    """
    /** What the paper's one light gives a surface whose normal is `n` (TD-103). Flat paper gets 1. */
    const val light = """
        float litBy(vec3 n) {
            vec3 L = normalize(vec3(-0.35, -0.55, 0.75));
            return (0.55 + 0.45 * max(dot(n, L), 0.0)) / (0.55 + 0.45 * L.z);
        }
    """
    /** How much of a pixel `px` wide the fold lying over the window covers at `q`, from the ring's centre. */
    const val flap = """
        float flapCover(vec2 q, float px) {
            float a = dot(q, flap.xy);
            vec2 m = q + 2.0 * (flap.z - a) * flap.xy;
            return clamp((flap.w - length(m)) / px + 0.5, 0.0, 1.0) * clamp((flap.z - a) / px + 0.5, 0.0, 1.0);
        }
    """
    /** The icon's field at `at` with the paper's grain: the tile's own texels while `still`. */
    private const val ground = """
        uniform sampler2D field, paper;
        vec3 groundAt(vec2 at, bool still) {
            vec3 f = textureLod(field, at / view.zw, 0.0).rgb;
            if (grain.w <= 0.0) return f;
            vec2 guv = (at - grain.xy) * grain.z;
            vec2 side = vec2(textureSize(paper, 0));
            vec4 g = still ? texelFetch(paper, ivec2(floor(fract(guv) * side)), 0) : textureLod(paper, guv, 0.0);
            return clamp(f * (1.0 - g.a * grain.w) + g.rgb * grain.w, 0.0, 1.0);
        }
    """
    /** A soft step, `w` its spread: close to a Gaussian's sum. */
    private const val soft = "float soft(float x, float w) { return 0.5 + 0.5 * tanh(clamp(1.25 * x / w, -8.0, 8.0)); }\n"

    private fun uniforms(names: List<String>) = names.joinToString("") { "uniform vec4 $it;\n" }

    private val dive = head + uniforms(PaperDive.names) + flap + """
        vec4 project(vec2 at) {
            vec2 ndc = (cam.xy + (at - cam.xy) * cam.z - view.xy) * 2.0 / view.zw;
            return vec4(ndc.x, -ndc.y, 0.0, 1.0);
        }
    """

    /** The part of the sheet that the screen shows. */
    val sheetVertex = dive + """
        out vec2 at;
        void main() {
            vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * view.zw;
            at = cam.xy + (corner - cam.xy) / cam.z;
            gl_Position = project(at);
        }
    """

    val sheetFragment = dive + pictures + light + ground + """
        uniform sampler2D mark;
        in vec2 at;
        out vec4 color;
        void main() {
            vec2 q = at - hole.xy;
            float rho = length(q), r0 = hole.z;
            vec2 muv = (at - tile.xy) / tile.zw;
            float px = max(0.5 * (length(dFdx(at)) + length(dFdy(at))), 1e-4);
            vec3 f = groundAt(at, shade.w > 0.5);
            if (shade.w > 0.5) {
                vec4 m = exactly(mark, muv);
                color = rho < r0 + 1.5 ? m : vec4(m.rgb + f * (1.0 - m.a), 1.0);
                return;
            }
            float over = flapCover(q, px);
            float cover = 1.0 - clamp((r0 - rho) / px + 0.5, 0.0, 1.0) * (1.0 - over);
            if (cover <= 0.002) discard;
            vec4 m = smoothly(mark, muv);
            vec3 c = rho < r0 + 1.5 ? clamp(m.rgb / max(m.a, 0.004), 0.0, 1.0) : m.rgb + f * (1.0 - m.a);
            float bevel = edge.y * (1.0 - smoothstep(0.0, edge.x, rho - r0)) * (1.0 - over);
            if (bevel > 0.0) {
                float lit = litBy(normalize(vec3(-q / max(rho, 1e-3) * bevel, 1.0)));
                c = lit > 1.0 ? mix(c, vec3(1.0), (lit - 1.0) * 1.6) : mix(c, shadeColor.rgb, (1.0 - lit) * 0.5);
            }
            color = vec4(c * cover, cover);
        }
    """

    val holeVertex = dive + """
        out vec2 at;
        void main() {
            vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;
            at = hole.xy + corner * (hole.z + 28.0);
            gl_Position = project(at);
        }
    """

    val holeFragment = dive + pictures + """
        uniform sampler2D dawn;
        in vec2 at;
        out vec4 color;
        void main() {
            vec2 q = at - hole.xy;
            if (shade.w > 0.5) {
                color = exactly(dawn, (at - vtile.xy) / vtile.zw);
                return;
            }
            vec4 v = smoothly(dawn, (hole.xy + q / shade.y - vtile.xy) / vtile.zw) * shade.x;
            vec2 qs = q - depth.xy;
            float lit = smoothstep(-0.5 * depth.z, 0.5 * depth.z, hole.z - length(qs)) * (1.0 - flapCover(qs, depth.z));
            color = vec4(v.rgb, v.a + (1.0 - v.a) * shade.z * 0.28 * (1.0 - lit));
        }
    """

    private val fold = head + uniforms(PaperFold.names) + """
        vec2 across() { return vec2(-bend.y, bend.x); }
        vec4 project(vec3 pos) {
            float w = (bend.w - pos.z) / bend.w;
            vec2 ndc = (pos.xy - view.xy) * 2.0 / view.zw;
            return vec4(ndc.x, -ndc.y, 0.0, w);
        }
    """

    /** A row: where the paper is along the normal while flat, where it is now, its height, how far it has turned. */
    val cornerVertex = fold + """
        uniform vec4 rows[${SplashFold.MOST_ROWS}];
        out vec2 lies;
        out float turned;
        void main() {
            vec4 row = rows[int(span.z) + (gl_VertexID >> 1)];
            float side = (gl_VertexID & 1) == 1 ? span.x : -span.x;
            lies = vec2(row.x, side);
            turned = row.w;
            gl_Position = project(vec3(ring.xy + bend.xy * row.y + across() * side, row.z));
        }
    """

    val cornerFragment = fold + pictures + light + """
        uniform sampler2D paper;
        in vec2 lies;
        in float turned;
        out vec4 color;
        vec2 uvOf(vec2 q) { return (ring.xy + bend.xy * q.x + across() * q.y - rect.xy) / rect.zw; }
        void main() {
            float r = length(lies);
            float px = max(length(vec2(dFdx(r), dFdy(r))), 1e-4);
            if (lies.x <= span.y) {
                color = exactly(paper, uvOf(lies));
                return;
            }
            float cover = clamp((ring.z - r) / px + 0.5, 0.0, 1.0);
            if (cover <= 0.002) discard;
            bool front = turned < 1.5707963;
            float s = sin(turned), k = cos(turned);
            float lit = litBy(front ? vec3(-bend.xy * s, k) : vec3(bend.xy * s, -k));
            if (front) {
                // The paper's own colour, from inside its picture's soft outline. Moved along the crease only: toward the middle it would leave the picture.
                float rim = sqrt(max((ring.z - 0.8) * (ring.z - 0.8) - lies.x * lies.x, 0.0));
                vec4 c = smoothly(paper, uvOf(vec2(lies.x, clamp(lies.y, -rim, rim))));
                color = vec4(mix(clamp(c.rgb / max(c.a, 0.004), 0.0, 1.0), shadow.rgb, 0.62 * clamp(1.0 - lit, 0.0, 1.0)) * cover, cover);
                return;
            }
            float d = clamp((lies.x - bend.z) / (ring.z - bend.z), 0.0, 1.0);
            vec3 b = d < 0.18 ? mix(back0.rgb, back1.rgb, d / 0.18)
                : d < 0.6 ? mix(back1.rgb, back2.rgb, (d - 0.18) / 0.42)
                : mix(back2.rgb, back3.rgb, (d - 0.6) / 0.4);
            color = vec4(mix(b, deep.rgb, clamp(1.0 - lit, 0.0, 1.0)) * cover, cover);
        }
    """

    val quadVertex = fold + """
        out vec2 at;
        out vec2 uv;
        void main() {
            uv = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
            at = tile.xy + uv * tile.zw;
            gl_Position = project(vec3(at, 0.0));
        }
    """

    val restFragment = fold + pictures + """
        uniform sampler2D resting;
        in vec2 uv;
        out vec4 color;
        void main() { color = exactly(resting, uv) * shade.y; }
    """

    /** A row: where a piece's shadow falls along the normal, how far it slides along the crease, half its length, its softness. */
    val castFragment = fold + soft + """
        uniform vec4 rows[${SplashFold.CASTERS}];
        in vec2 at;
        out vec4 color;
        void main() {
            vec2 q = at - ring.xy;
            float x = dot(q, bend.xy), y = dot(q, across());
            float dark = 0.0;
            float before = soft(x - rows[0].x, rows[0].w);
            for (int i = 1; i < ${SplashFold.CASTERS}; i++) {
                vec4 row = rows[i];
                float now = soft(x - row.x, row.w);
                float v = y - row.y;
                dark += abs(now - before) * soft(row.z - v, row.w) * soft(row.z + v, row.w);
                before = now;
            }
            float rho = length(q);
            float window = clamp(ring.w - rho + 0.5, 0.0, 1.0), off = clamp(rho - ring.z + 0.5, 0.0, 1.0);
            float a = shade.x * mix(mix(1.0, shade.w, off), shade.z, window) * clamp(dark, 0.0, 1.0);
            color = vec4(shadow.rgb * a, a);
        }
    """

    private val rise = head + uniforms(PaperRise.names) + """
        vec4 project(vec2 at) {
            vec2 ndc = (at - view.xy) * 2.0 / view.zw;
            return vec4(ndc.x, -ndc.y, 0.0, 1.0);
        }
    """

    /** One of the pictures that come up with the mark, in `frame`, larger about the ring's centre. */
    private fun lifted(frame: String) = rise + """
        out vec2 at;
        void main() {
            at = $frame.xy + vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * $frame.zw;
            gl_Position = project(ring.xy + (at - ring.xy) * look.x);
        }
    """

    val groundVertex = rise + """
        out vec2 at;
        void main() {
            at = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * view.zw;
            gl_Position = project(at);
        }
    """

    /** The field, and on it round the mark the shadow of the mark while it is up. The shadow moves and grows with the mark. */
    val groundFragment = rise + ground + """
        in vec2 at;
        out vec4 color;
        // A Gaussian's sum, `w` its deviation.
        float blurred(float x, float w) { return 0.5 + 0.5 * tanh(clamp(0.85 * x / w, -8.0, 8.0)); }
        // The ring, and the stem outside it: in the corner between them both shadows add up. Near the ring's middle the stem has no paper of its own.
        float shadowAt(vec2 p, float w) {
            float r = length(p - ring.xy), disc = blurred(ring.z - r, w);
            float leg = blurred(p.x - stem.x, w) * blurred(stem.y - p.x, w) * blurred(p.y - ring.y - 0.25 * ring.z, w) * blurred(stem.z - p.y, w);
            return disc * blurred(r - ring.w, w) + leg * (1.0 - disc);
        }
        // How far outside the mark, with the stem's round foot.
        float outside(vec2 p) {
            float r = length(p - ring.xy);
            vec2 foot = vec2(abs(p.x - 0.5 * (stem.x + stem.y)) - 0.5 * (stem.y - stem.x), p.y - stem.z) + stem.w;
            float leg = length(max(foot, 0.0)) + min(max(foot.x, foot.y), 0.0) - stem.w;
            return min(max(r - ring.z, ring.w - r), p.y > ring.y ? leg : 1000.0);
        }
        void main() {
            vec3 f = groundAt(at, true);
            if (thrown.w > 0.0) {
                vec2 p = ring.xy + (at - ring.xy) / look.x;
                float a = thrown.w * shadowAt(p - thrown.xy, thrown.z) * clamp(outside(p) * light.w + 0.5, 0.0, 1.0);
                f = mix(f, tint.rgb, a);
            }
            color = vec4(f, 1.0);
        }
    """

    val dawnVertex = lifted("vtile")
    val dawnFragment = rise + pictures + """
        uniform sampler2D dawn;
        in vec2 at;
        out vec4 color;
        void main() { color = smoothly(dawn, (at - vtile.xy) / vtile.zw) * look.z; }
    """

    val markVertex = lifted("tile")
    /** The ring and its flat corner fade as one picture: each by itself, their common edge would show as a line. */
    val markFragment = rise + pictures + """
        uniform sampler2D base, corner;
        in vec2 at;
        out vec4 color;
        void main() {
            vec4 front = smoothly(corner, (at - rect.xy) / rect.zw);
            color = (front + smoothly(base, (at - tile.xy) / tile.zw) * (1.0 - front.a)) * look.y;
        }
    """

    val pressVertex = lifted("press")
    /** The light on the pressed paper, and the same once more while the paper is pulled. */
    val pressFragment = rise + pictures + """
        uniform sampler2D dark, bright;
        in vec2 at;
        out vec4 color;
        void main() {
            vec2 uv = (at - press.xy) / press.zw;
            vec4 s = smoothly(dark, uv), h = smoothly(bright, uv);
            vec4 c = s * light.x;
            c = h * light.y + c * (1.0 - h.a * light.y);
            c = s * light.z + c * (1.0 - s.a * light.z);
            color = h * light.z + c * (1.0 - h.a * light.z);
        }
    """
}
