#version 330 compatibility

// Orthographic full-screen pass. Let Iris supply the game projection.
void main() {
    gl_Position = ftransform();
}
