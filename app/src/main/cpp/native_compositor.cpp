// Throwaway native GL compositor prototype for issue #76 (plan B spike).
//
// The JNI entry point mirrors the Kotlin compositor's per-frame work: N
// textured quads, each with a dest rect, rotation, alpha, crop and an optional
// linear mask with feather, drawn into an offscreen FBO with premultiplied
// blending. Every call ends in glFinish so the measured wall time is
// "CPU submit + GPU done", not a queue depth.
//
// This file is not part of the production preview path. It exists to put a
// number on the JNI + C++ driver-call overhead against the Kotlin path.

#include <jni.h>

#include <android/bitmap.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>

#include <atomic>
#include <cmath>
#include <cstdint>
#include <mutex>
#include <vector>

namespace {

constexpr const char *kTag = "NativeCompositor";

// One op is 16 floats, fixed stride. Keep in sync with NativeOps in
// ui/DebugNativeCompareScreen.kt.
//  0..3  dest rect (l, t, r, b) in project pixels, y down
//  4     alpha
//  5     rotation, degrees
//  6     mask angle, degrees (direction of the kept side's normal)
//  7     mask offset, pixels along that normal from the frame centre
//  8     mask feather, pixels
//  9     mask enabled (0/1)
// 10..13 source crop (l, t, r, b), normalised 0..1
// 14..15 reserved
constexpr int kOpStride = 16;

struct GpuState {
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;

    GLuint program = 0;
    GLuint vao = 0;
    GLuint vbo = 0;
    GLuint fbo = 0;
    GLuint fboTexture = 0;

    GLint uMvp = -1;
    GLint uSrc = -1;
    GLint uFrameSize = -1;
    GLint uAlpha = -1;
    GLint uMaskEnabled = -1;
    GLint uMaskDir = -1;
    GLint uMaskOffset = -1;
    GLint uMaskFeather = -1;
    GLint uFrameCenter = -1;

    int width = 0;
    int height = 0;
    bool ready = false;

    std::mutex mutex;
};

GpuState g;

void logGl(const char *stage) {
    GLenum err = glGetError();
    while (err != GL_NO_ERROR) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "GL error 0x%x at %s", err, stage);
        err = glGetError();
    }
}

GLuint compileShader(GLenum type, const char *source) {
    GLuint shader = glCreateShader(type);
    if (shader == 0) return 0;
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint ok = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (ok == GL_FALSE) {
        char log[1024];
        glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
        __android_log_print(ANDROID_LOG_ERROR, kTag, "shader compile failed: %s", log);
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

GLuint linkProgram(const char *vertexSource, const char *fragmentSource) {
    GLuint vs = compileShader(GL_VERTEX_SHADER, vertexSource);
    if (vs == 0) return 0;
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, fragmentSource);
    if (fs == 0) {
        glDeleteShader(vs);
        return 0;
    }
    GLuint program = glCreateProgram();
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glLinkProgram(program);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint ok = GL_FALSE;
    glGetProgramiv(program, GL_LINK_STATUS, &ok);
    if (ok == GL_FALSE) {
        char log[1024];
        glGetProgramInfoLog(program, sizeof(log), nullptr, log);
        __android_log_print(ANDROID_LOG_ERROR, kTag, "program link failed: %s", log);
        glDeleteProgram(program);
        return 0;
    }
    return program;
}

const char *kVertexShader = R"(#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUV;
uniform mat4 uMvp;
uniform vec4 uSrc;
uniform vec2 uFrameSize;
out vec2 vUV;
out vec2 vFramePos;
void main() {
    gl_Position = uMvp * vec4(aPos, 0.0, 1.0);
    vUV = mix(uSrc.xy, uSrc.zw, aUV);
    // Project-frame pixel position of this vertex, for the mask.
    vFramePos = vec2(
        (gl_Position.x * 0.5 + 0.5) * uFrameSize.x,
        (0.5 - gl_Position.y * 0.5) * uFrameSize.y);
}
)";

// Linear mask with feather: keep the half-plane on the positive side of the
// mask direction, smoothstep over +/- feather. Textures are premultiplied, so
// the mask scales both colour and alpha.
const char *kFragmentShader = R"(#version 300 es
precision mediump float;
uniform sampler2D uTex;
uniform float uAlpha;
uniform float uMaskEnabled;
uniform vec2 uMaskDir;
uniform vec2 uFrameCenter;
uniform float uMaskOffset;
uniform float uMaskFeather;
in vec2 vUV;
in vec2 vFramePos;
out vec4 fragColor;
void main() {
    vec4 c = texture(uTex, vUV) * uAlpha;
    float m = 1.0;
    if (uMaskEnabled > 0.5) {
        float d = dot(vFramePos - uFrameCenter, uMaskDir) - uMaskOffset;
        float f = max(uMaskFeather, 0.5);
        m = smoothstep(-f, f, d);
    }
    fragColor = c * m;
}
)";

bool createEgl() {
    if (g.display != EGL_NO_DISPLAY && g.context != EGL_NO_CONTEXT &&
        g.surface != EGL_NO_SURFACE) {
        eglMakeCurrent(g.display, g.surface, g.surface, g.context);
        return true;
    }
    g.display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (g.display == EGL_NO_DISPLAY) return false;
    EGLint major = 0, minor = 0;
    if (!eglInitialize(g.display, &major, &minor)) {
        g.display = EGL_NO_DISPLAY;
        return false;
    }
    const EGLint configAttribs[] = {
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 0,
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, 0x0040 /* EGL_OPENGL_ES3_BIT */,
        EGL_NONE,
    };
    EGLConfig config = nullptr;
    EGLint count = 0;
    if (!eglChooseConfig(g.display, configAttribs, &config, 1, &count) || count == 0) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "no ES3 pbuffer config");
        return false;
    }
    const EGLint contextAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    g.context = eglCreateContext(g.display, config, EGL_NO_CONTEXT, contextAttribs);
    if (g.context == EGL_NO_CONTEXT) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "eglCreateContext failed 0x%x",
                            eglGetError());
        return false;
    }
    const EGLint surfaceAttribs[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    g.surface = eglCreatePbufferSurface(g.display, config, surfaceAttribs);
    if (g.surface == EGL_NO_SURFACE) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "eglCreatePbufferSurface failed 0x%x",
                            eglGetError());
        return false;
    }
    if (!eglMakeCurrent(g.display, g.surface, g.surface, g.context)) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "eglMakeCurrent failed 0x%x",
                            eglGetError());
        return false;
    }
    __android_log_print(ANDROID_LOG_INFO, kTag, "EGL %d.%d ready: %s", major, minor,
                        glGetString(GL_RENDERER));
    return true;
}

bool buildProgram() {
    if (g.program != 0) return true;
    g.program = linkProgram(kVertexShader, kFragmentShader);
    if (g.program == 0) return false;
    g.uMvp = glGetUniformLocation(g.program, "uMvp");
    g.uSrc = glGetUniformLocation(g.program, "uSrc");
    g.uFrameSize = glGetUniformLocation(g.program, "uFrameSize");
    g.uAlpha = glGetUniformLocation(g.program, "uAlpha");
    g.uMaskEnabled = glGetUniformLocation(g.program, "uMaskEnabled");
    g.uMaskDir = glGetUniformLocation(g.program, "uMaskDir");
    g.uMaskOffset = glGetUniformLocation(g.program, "uMaskOffset");
    g.uMaskFeather = glGetUniformLocation(g.program, "uMaskFeather");
    g.uFrameCenter = glGetUniformLocation(g.program, "uFrameCenter");

    const float vertices[] = {
        // position      uv
        -1.f, -1.f, 0.f, 1.f,
        1.f, -1.f, 1.f, 1.f,
        -1.f, 1.f, 0.f, 0.f,
        1.f, 1.f, 1.f, 0.f,
    };
    glGenBuffers(1, &g.vbo);
    glBindBuffer(GL_ARRAY_BUFFER, g.vbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof(vertices), vertices, GL_STATIC_DRAW);
    glGenVertexArrays(1, &g.vao);
    glBindVertexArray(g.vao);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), nullptr);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float),
                          reinterpret_cast<const void *>(2 * sizeof(float)));
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    logGl("buildProgram");
    return true;
}

bool ensureFbo(int width, int height) {
    if (g.fbo != 0 && g.width == width && g.height == height) return true;
    if (g.fbo != 0) {
        glDeleteFramebuffers(1, &g.fbo);
        g.fbo = 0;
    }
    if (g.fboTexture != 0) {
        glDeleteTextures(1, &g.fboTexture);
        g.fboTexture = 0;
    }
    glGenTextures(1, &g.fboTexture);
    glBindTexture(GL_TEXTURE_2D, g.fboTexture);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA,
                 GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenFramebuffers(1, &g.fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, g.fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                           g.fboTexture, 0);
    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, 0);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "FBO incomplete 0x%x", status);
        return false;
    }
    g.width = width;
    g.height = height;
    return true;
}

bool ensureReady(int width, int height) {
    if (!createEgl()) return false;
    if (!buildProgram()) return false;
    return ensureFbo(width, height);
}

// Same matrix as DrawOp.matrix() / GlMatrix.pixelMatrix + translation:
// the unit quad is scaled to the dest rect in pixels, rotated in pixel space,
// then mapped to NDC with y up.
void buildMvp(const float *op, int width, int height, float *out) {
    const float left = op[0], top = op[1], right = op[2], bottom = op[3];
    const float rotation = op[5] * 3.14159265358979f / 180.0f;
    const float c = std::cos(rotation);
    const float s = std::sin(rotation);
    const float halfW = (right - left) * 0.5f;
    const float halfH = (bottom - top) * 0.5f;
    const float centreX = (left + right) * 0.5f;
    const float centreY = (top + bottom) * 0.5f;
    const float w = static_cast<float>(width);
    const float h = static_cast<float>(height);

    out[0] = c * halfW * 2.0f / w;
    out[1] = s * halfW * 2.0f / h;
    out[2] = 0.f;
    out[3] = 0.f;
    out[4] = -s * halfH * 2.0f / w;
    out[5] = c * halfH * 2.0f / h;
    out[6] = 0.f;
    out[7] = 0.f;
    out[8] = 0.f;
    out[9] = 0.f;
    out[10] = 1.f;
    out[11] = 0.f;
    out[12] = centreX * 2.0f / w - 1.0f;
    out[13] = 1.0f - centreY * 2.0f / h;
    out[14] = 0.f;
    out[15] = 1.f;
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_mymd_app_render_NativeCompositor_nativeInit(JNIEnv *, jobject, jint width,
                                                     jint height) {
    std::lock_guard<std::mutex> lock(g.mutex);
    if (!ensureReady(width, height)) return JNI_FALSE;
    g.ready = true;
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_mymd_app_render_NativeCompositor_nativeUploadBitmap(JNIEnv *env, jobject,
                                                             jobject bitmap) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return -1;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return -1;
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return -1;
    }
    std::lock_guard<std::mutex> lock(g.mutex);
    if (!createEgl()) {
        AndroidBitmap_unlockPixels(env, bitmap);
        return -1;
    }
    GLuint texture = 0;
    glGenTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, texture);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    // Android may pad rows; GLES3 row length is in pixels, not bytes.
    glPixelStorei(GL_UNPACK_ROW_LENGTH, info.stride / 4);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, info.width, info.height, 0, GL_RGBA,
                 GL_UNSIGNED_BYTE, pixels);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    glBindTexture(GL_TEXTURE_2D, 0);
    logGl("uploadBitmap");
    AndroidBitmap_unlockPixels(env, bitmap);
    return static_cast<jint>(texture);
}

JNIEXPORT jboolean JNICALL
Java_com_mymd_app_render_NativeCompositor_nativeRenderFrame(JNIEnv *env, jobject,
                                                            jint width, jint height,
                                                            jfloatArray ops,
                                                            jintArray textures) {
    if (ops == nullptr || textures == nullptr) return JNI_FALSE;
    // opCount == 0 is a valid "clear only" frame used by the spike harness to
    // isolate the fixed per-frame cost (clear + glFinish).
    const jsize opCount = env->GetArrayLength(textures);
    const jsize floatCount = env->GetArrayLength(ops);
    if (floatCount < opCount * kOpStride) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(g.mutex);
    if (!ensureReady(width, height)) return JNI_FALSE;

    jfloat *opData = env->GetFloatArrayElements(ops, nullptr);
    jint *textureData = env->GetIntArrayElements(textures, nullptr);
    if (opData == nullptr || textureData == nullptr) {
        if (opData) env->ReleaseFloatArrayElements(ops, opData, JNI_ABORT);
        if (textureData) env->ReleaseIntArrayElements(textures, textureData, JNI_ABORT);
        return JNI_FALSE;
    }

    glBindFramebuffer(GL_FRAMEBUFFER, g.fbo);
    glViewport(0, 0, width, height);
    glDisable(GL_DEPTH_TEST);
    glClearColor(0.f, 0.f, 0.f, 1.f);
    glClear(GL_COLOR_BUFFER_BIT);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);  // premultiplied
    glUseProgram(g.program);
    glUniform1i(glGetUniformLocation(g.program, "uTex"), 0);
    glUniform2f(g.uFrameSize, static_cast<float>(width), static_cast<float>(height));
    glUniform2f(g.uFrameCenter, width * 0.5f, height * 0.5f);
    glActiveTexture(GL_TEXTURE0);
    glBindVertexArray(g.vao);

    float mvp[16];
    for (jsize i = 0; i < opCount; i++) {
        if (textureData[i] <= 0) continue;
        const float *op = opData + i * kOpStride;
        buildMvp(op, width, height, mvp);
        glUniformMatrix4fv(g.uMvp, 1, GL_FALSE, mvp);
        glUniform4f(g.uSrc, op[10], op[11], op[12], op[13]);
        glUniform1f(g.uAlpha, op[4]);
        const bool maskOn = op[9] > 0.5f;
        glUniform1f(g.uMaskEnabled, maskOn ? 1.f : 0.f);
        if (maskOn) {
            const float radians = op[6] * 3.14159265358979f / 180.0f;
            glUniform2f(g.uMaskDir, std::cos(radians), std::sin(radians));
            glUniform1f(g.uMaskOffset, op[7]);
            glUniform1f(g.uMaskFeather, op[8]);
        }
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(textureData[i]));
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    glBindVertexArray(0);
    glBindTexture(GL_TEXTURE_2D, 0);
    // The spike's timing contract: CPU submit plus GPU completion.
    glFinish();
    logGl("renderFrame");

    env->ReleaseFloatArrayElements(ops, opData, JNI_ABORT);
    env->ReleaseIntArrayElements(textures, textureData, JNI_ABORT);
    return JNI_TRUE;
}

JNIEXPORT jintArray JNICALL
Java_com_mymd_app_render_NativeCompositor_nativeReadPixels(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g.mutex);
    if (!g.ready || g.fbo == 0) return nullptr;
    const int width = g.width;
    const int height = g.height;
    std::vector<uint8_t> rgba(static_cast<size_t>(width) * height * 4);
    glBindFramebuffer(GL_FRAMEBUFFER, g.fbo);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, rgba.data());
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    logGl("readPixels");

    jintArray out = env->NewIntArray(width * height);
    if (out == nullptr) return nullptr;
    std::vector<jint> argb(static_cast<size_t>(width) * height);
    for (int i = 0; i < width * height; i++) {
        const uint8_t r = rgba[i * 4 + 0];
        const uint8_t g8 = rgba[i * 4 + 1];
        const uint8_t b = rgba[i * 4 + 2];
        const uint8_t a = rgba[i * 4 + 3];
        argb[i] = (static_cast<jint>(a) << 24) | (static_cast<jint>(r) << 16) |
                  (static_cast<jint>(g8) << 8) | static_cast<jint>(b);
    }
    env->SetIntArrayRegion(out, 0, width * height, argb.data());
    return out;
}

JNIEXPORT jint JNICALL
Java_com_mymd_app_render_NativeCompositor_nativeEmpty(JNIEnv *, jobject) {
    static std::atomic<int> counter{0};
    return ++counter;
}

JNIEXPORT void JNICALL
Java_com_mymd_app_render_NativeCompositor_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g.mutex);
    if (g.display == EGL_NO_DISPLAY) return;
    eglMakeCurrent(g.display, g.surface, g.surface, g.context);
    if (g.fbo != 0) glDeleteFramebuffers(1, &g.fbo);
    if (g.fboTexture != 0) glDeleteTextures(1, &g.fboTexture);
    if (g.vbo != 0) glDeleteBuffers(1, &g.vbo);
    if (g.vao != 0) glDeleteVertexArrays(1, &g.vao);
    if (g.program != 0) glDeleteProgram(g.program);
    eglMakeCurrent(g.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (g.surface != EGL_NO_SURFACE) eglDestroySurface(g.display, g.surface);
    if (g.context != EGL_NO_CONTEXT) eglDestroyContext(g.display, g.context);
    eglTerminate(g.display);
    // GpuState holds a mutex, so reset field by field rather than assigning.
    g.display = EGL_NO_DISPLAY;
    g.context = EGL_NO_CONTEXT;
    g.surface = EGL_NO_SURFACE;
    g.program = 0;
    g.vao = 0;
    g.vbo = 0;
    g.fbo = 0;
    g.fboTexture = 0;
    g.width = 0;
    g.height = 0;
    g.ready = false;
}

}  // extern "C"
