package com.plainbrowser.ui.designsystem

/** The iPhone's shaders of the sheet and of its corner (iOS `splashShaderSource`, `splashFoldShaderSource`) in GLSL, line for line. */
internal object PaperShaders {
    private const val head = "#version 300 es\nprecision highp float;\nprecision highp sampler2D;\n"

    /** Metal's sampler is clear outside the picture; that of OpenGL ES 3.0 repeats its edge. */
    private const val pictures = """
        vec4 smoothly(sampler2D picture, vec2 uv, float level) {
            vec2 at = min(uv, 1.0 - uv) * vec2(textureSize(picture, 0)) + 0.5;
            return textureLod(picture, uv, level) * clamp(min(at.x, at.y), 0.0, 1.0);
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

    private val dive = head + PaperDive.names.joinToString("") { "uniform vec4 $it;\n" } + flap + """
        vec4 project(vec3 pos) {
            float zoom = cam.z, D = cam.w;
            vec3 p = vec3(cam.xy + (pos.xy - cam.xy) * zoom, pos.z * zoom);
            float w = (D - p.z) / D;
            vec2 ndc = (p.xy - view.xy) * 2.0 / view.zw;
            return vec4(ndc.x, -ndc.y, (-p.z / 2000.0) * w, w);
        }
    """

    val sheetVertex = dive + """
        layout(location = 0) in vec3 mesh;
        out vec2 at;
        out vec3 normal;
        out float behind;
        out float lifted;
        void main() {
            float rho = mesh.x;
            vec2 dir = vec2(cos(mesh.y), sin(mesh.y));
            vec2 c = hole.xy;
            at = c + dir * rho;
            lifted = mesh.z * curl.w;
            float p = hole.z + (curl.x - hole.z) * lifted;
            float R = max(curl.y * lifted, 0.05);
            float s = p - rho;
            vec3 pos = vec3(at, 0.0);
            normal = vec3(0.0, 0.0, 1.0);
            if (s > 0.0 && lifted > 0.002) {
                float phi = min(s / R, curl.z);
                float e = s - R * phi;
                float along = R * sin(phi) + e * cos(phi);
                pos = vec3(c + dir * (p - along), R * (1.0 - cos(phi)) + e * sin(phi));
                normal = vec3(dir * sin(phi), cos(phi));
            }
            behind = s;
            gl_Position = project(pos);
        }
    """

    val sheetFragment = dive + pictures + light + """
        uniform sampler2D mark, field, paper;
        in vec2 at;
        in vec3 normal;
        in float behind;
        in float lifted;
        out vec4 color;
        void main() {
            vec2 q = at - hole.xy;
            float rho = length(q), r0 = hole.z;
            vec2 muv = (at - tile.xy) / tile.zw;
            float px = max(0.5 * (length(dFdx(at)) + length(dFdy(at))), 1e-4);
            vec3 f = textureLod(field, at / view.zw, 0.0).rgb;
            if (grain.w > 0.0) {
                vec2 guv = (at - grain.xy) * grain.z;
                vec2 side = vec2(textureSize(paper, 0));
                vec4 g = shade.w > 0.5 ? texelFetch(paper, ivec2(floor(fract(guv) * side)), 0) : textureLod(paper, guv, 0.0);
                f = clamp(f * (1.0 - g.a * grain.w) + g.rgb * grain.w, 0.0, 1.0);
            }
            if (shade.w > 0.5) {
                vec4 m = exactly(mark, muv);
                if (rho < r0 + 1.5) {
                    if (m.a <= 0.002) discard;
                    color = m;
                } else {
                    color = vec4(m.rgb + f * (1.0 - m.a), 1.0);
                }
                return;
            }
            float open = clamp((r0 - rho) / px + 0.5, 0.0, 1.0) * (1.0 - flapCover(q, px));
            float cover = 1.0 - open;
            if (cover <= 0.002) discard;
            vec4 m = smoothly(mark, muv, 0.0);
            vec3 c = rho < r0 + 1.5 ? clamp(m.rgb / max(m.a, 0.004), 0.0, 1.0) : m.rgb + f * (1.0 - m.a);
            float len = length(normal);
            vec3 n = len > 1e-3 ? normal / len : vec3(0.0, 0.0, 1.0);
            if (gl_FrontFacing) {
                c *= litBy(n);
                if (behind <= 0.0 && lip.y > 0.0 && lifted > 0.002) {
                    float away = 0.5 + 0.5 * dot(q / max(rho, 1e-3), normalize(vec2(0.35, 0.6)));
                    float k = lifted / max(curl.w, 1e-3);
                    float reach = r0 + (lip.x - r0) * k;
                    c = mix(c, shadeColor.rgb, lip.y * k * exp(-max(rho - reach, 0.0) / (1.0 + 2.6 * away)));
                }
                color = vec4(c * cover, cover);
                return;
            }
            float k = clamp(behind / (lip.z * max(lifted, 1e-3)), 0.0, 1.0);
            vec3 b = k < 0.18 ? mix(back0.rgb, back1.rgb, k / 0.18)
                : k < 0.6 ? mix(back1.rgb, back2.rgb, (k - 0.18) / 0.42)
                : mix(back2.rgb, back3.rgb, (k - 0.6) / 0.4);
            color = vec4(b * min(litBy(-n), 1.04) * cover, cover);
        }
    """

    val holeVertex = dive + """
        out vec2 at;
        void main() {
            vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;
            at = hole.xy + corner * (hole.z + 28.0);
            gl_Position = project(vec3(at, 0.0));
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
            vec4 v = smoothly(dawn, (hole.xy + q / shade.y - vtile.xy) / vtile.zw, 0.0) * shade.x;
            vec2 qs = q - depth.xy;
            float lit = smoothstep(-0.5 * depth.z, 0.5 * depth.z, depth.w - length(qs)) * (1.0 - flapCover(qs, depth.z));
            color = vec4(v.rgb, v.a + (1.0 - v.a) * shade.z * 0.42 * (1.0 - lit));
        }
    """

    private val fold = head + PaperFold.names.joinToString("") { "uniform vec4 $it;\n" } + """
        vec4 project(vec3 pos) {
            float w = (curl.w - pos.z) / curl.w;
            vec2 ndc = (pos.xy - view.xy) * 2.0 / view.zw;
            return vec4(ndc.x, -ndc.y, (-pos.z / 2000.0) * w, w);
        }
    """
    private const val bend = """
        const int N = ${PaperFold.grid};
        vec3 pos, turned;
        vec2 place;
        float s;
        void bend() {
            place = vec2(float(gl_VertexID % N), float(gl_VertexID / N)) / float(N - 1);
            vec2 x = rect.xy + place * rect.zw;
            vec2 d = peel.zw;
            float R = curl.y;
            s = curl.x - dot(x - peel.xy, d);
            pos = vec3(x, 0.0);
            turned = vec3(0.0, 0.0, 1.0);
            if (s > 0.0) {
                float phi = min(s / R, curl.z);
                float e = s - R * phi;
                float along = R * sin(phi) + e * cos(phi);
                pos = vec3(x + d * (s - along), R * (1.0 - cos(phi)) + e * sin(phi));
                turned = vec3(d * sin(phi), cos(phi));
            }
            s = max(s, 0.0);
        }
    """

    val cornerVertex = fold + bend + """
        out vec2 uv;
        out vec3 normal;
        out float behind;
        void main() {
            bend();
            uv = place;
            normal = turned;
            behind = s;
            gl_Position = project(pos);
        }
    """

    val cornerFragment = fold + pictures + light + """
        uniform sampler2D paper, under;
        in vec2 uv;
        in vec3 normal;
        in float behind;
        out vec4 color;
        void main() {
            if (behind <= 0.0 && gl_FrontFacing) {
                color = exactly(paper, uv);
                return;
            }
            vec4 c = gl_FrontFacing ? smoothly(paper, uv, 0.0) : smoothly(under, uv, 0.0);
            if (c.a <= 0.002) discard;
            vec3 n = normalize(normal);
            if (gl_FrontFacing) {
                color = vec4(c.rgb * litBy(n), c.a);
                return;
            }
            float R = curl.y;
            float deep = mix(0.82, 1.0, smoothstep(0.0, 1.5 * R, behind - 1.5707963 * R));
            color = vec4(c.rgb * min(litBy(-n), 1.04) * deep, c.a);
        }
    """

    val shadowVertex = fold + bend + """
        out vec2 uv;
        out float z;
        out vec2 at;
        void main() {
            bend();
            uv = place;
            z = max(pos.z, 0.0);
            at = pos.xy + z * shade.y * vec2(0.35, 0.6);
            gl_Position = project(vec3(at, 0.01));
        }
    """

    val shadowFragment = fold + pictures + """
        uniform sampler2D paper;
        in vec2 uv;
        in float z;
        in vec2 at;
        out vec4 color;
        void main() {
            float contact = smoothstep(0.0, 1.5, z) * clamp(length(at - hole.xy) - hole.z + 0.5, 0.0, 1.0);
            if (contact <= 0.0) discard;
            float o = shade.x * contact * smoothly(paper, uv, log2(1.0 + z / 2.0)).a;
            if (o <= 0.002) discard;
            color = vec4(0.0, 0.0, 0.0, o);
        }
    """

    val quadVertex = fold + """
        out vec2 uv;
        void main() {
            uv = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
            gl_Position = project(vec3(tile.xy + uv * tile.zw, 0.0));
        }
    """

    val quadFragment = fold + pictures + """
        uniform sampler2D contact;
        in vec2 uv;
        out vec4 color;
        void main() {
            color = exactly(contact, uv) * shade.z;
            if (color.a <= 0.002) discard;
        }
    """
}
