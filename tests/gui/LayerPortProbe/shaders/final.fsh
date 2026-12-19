#version 330 compatibility

uniform sampler2D colortex0;
layout(location = 0) out vec4 color;

void main() {
    ivec2 at = ivec2(gl_FragCoord.xy);
    vec3 scene = texelFetch(colortex0, at, 0).rgb;
    // Keep the content of the rendered world. Reduce intensity slightly to
    // distinguish the post-processing pass from the unmodified framebuffer.
    color = vec4(scene * vec3(0.94, 0.97, 1.0), 1.0);

    // Known 4-stripe marker, outside the central area used to verify motion.
    if (at.x >= 48 && at.x < 80 && at.y >= 56 && at.y < 72) {
        int stripe = (at.x - 48) / 8;
        color = stripe == 0 ? vec4(1, 0, 0, 1) :
                stripe == 1 ? vec4(0, 1, 0, 1) :
                stripe == 2 ? vec4(0, 0, 1, 1) : vec4(1, 0, 1, 1);
    }
}
