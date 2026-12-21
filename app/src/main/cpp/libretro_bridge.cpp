#include <jni.h>
#include <dlfcn.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <unordered_map>
#include <mutex>
#include <atomic>
#include <cstdarg>
#include <fstream>
#include "libretro.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RetroBridge", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RetroBridge", __VA_ARGS__)

namespace {
    // Dynamic AAudio bindings: compiles cleanly on minSdk 24, enables low-latency audio on Android 8+.
    struct AAudioStream;
    struct AAudioStreamBuilder;
    constexpr int32_t AAUDIO_OK_VAL = 0;
    constexpr int32_t AAUDIO_FORMAT_PCM_I16_VAL = 1;
    constexpr int32_t AAUDIO_PERF_LOW_LATENCY_VAL = 12;

    using fn_create_builder = int32_t (*)(AAudioStreamBuilder**);
    using fn_set_i32 = void (*)(AAudioStreamBuilder*, int32_t);
    using fn_open_stream = int32_t (*)(AAudioStreamBuilder*, AAudioStream**);
    using fn_delete_builder = int32_t (*)(AAudioStreamBuilder*);
    using fn_start = int32_t (*)(AAudioStream*);
    using fn_close = int32_t (*)(AAudioStream*);
    using fn_write = int32_t (*)(AAudioStream*, const void*, int32_t, int64_t);

    void *g_aaudio_lib = nullptr;
    AAudioStream *g_audio_stream = nullptr;
    fn_create_builder p_aaudio_create = nullptr;
    fn_set_i32 p_aaudio_set_rate = nullptr;
    fn_set_i32 p_aaudio_set_channels = nullptr;
    fn_set_i32 p_aaudio_set_format = nullptr;
    fn_set_i32 p_aaudio_set_perf = nullptr;
    fn_open_stream p_aaudio_open = nullptr;
    fn_delete_builder p_aaudio_delete_builder = nullptr;
    fn_start p_aaudio_start = nullptr;
    fn_close p_aaudio_close = nullptr;
    fn_write p_aaudio_write = nullptr;

    void *g_core_handle = nullptr;
    void (*p_retro_init)(void) = nullptr;
    void (*p_retro_deinit)(void) = nullptr;
    void (*p_retro_reset)(void) = nullptr;
    void (*p_retro_set_environment)(retro_environment_t) = nullptr;
    void (*p_retro_set_video_refresh)(retro_video_refresh_t) = nullptr;
    void (*p_retro_set_audio_sample)(retro_audio_sample_t) = nullptr;
    void (*p_retro_set_audio_sample_batch)(retro_audio_sample_batch_t) = nullptr;
    void (*p_retro_set_input_poll)(retro_input_poll_t) = nullptr;
    void (*p_retro_set_input_state)(retro_input_state_t) = nullptr;
    void (*p_retro_get_system_av_info)(struct retro_system_av_info*) = nullptr;
    bool (*p_retro_load_game)(const struct retro_game_info*) = nullptr;
    void (*p_retro_unload_game)(void) = nullptr;
    void (*p_retro_run)(void) = nullptr;
    size_t (*p_retro_serialize_size)(void) = nullptr;
    bool (*p_retro_serialize)(void*, size_t) = nullptr;
    bool (*p_retro_unserialize)(const void*, size_t) = nullptr;

    std::string g_core_path, g_game_path, g_system_dir, g_save_dir;
    std::string g_last_error;
    std::unordered_map<std::string, std::string> g_vars;
    std::mutex g_mutex;

    retro_hw_render_callback g_hw_render = {};
    enum retro_pixel_format g_pixel_format = RETRO_PIXEL_FORMAT_RGB565;

    std::atomic<uint32_t> g_buttons{0};
    std::atomic<int16_t> g_analog_x{0};
    std::atomic<int16_t> g_analog_y{0};
    std::atomic<bool> g_game_loaded{false};
    std::atomic<bool> g_vars_updated{false};
    std::atomic<bool> g_paused{false};
    std::atomic<int> g_aspect_mode{0};
    std::atomic<bool> g_linear_filter{true};
    std::atomic<int> g_fbo_max_w{1440};
    std::atomic<int> g_fbo_max_h{816};

    int g_screen_w = 1280, g_screen_h = 720;
    int g_active_fbo_w = 960, g_active_fbo_h = 544;
    bool g_is_gles3 = true;

    GLuint g_fbo = 0, g_fbo_tex = 0, g_fbo_rbo = 0;
    GLuint g_sw_tex = 0;
    GLuint g_program = 0, g_vbo = 0;
    GLint g_attr_pos = 0, g_attr_uv = 1, g_uni_tex = -1;

    void reset_core_symbols() {
        p_retro_init = nullptr;
        p_retro_deinit = nullptr;
        p_retro_reset = nullptr;
        p_retro_set_environment = nullptr;
        p_retro_set_video_refresh = nullptr;
        p_retro_set_audio_sample = nullptr;
        p_retro_set_audio_sample_batch = nullptr;
        p_retro_set_input_poll = nullptr;
        p_retro_set_input_state = nullptr;
        p_retro_get_system_av_info = nullptr;
        p_retro_load_game = nullptr;
        p_retro_unload_game = nullptr;
        p_retro_run = nullptr;
        p_retro_serialize_size = nullptr;
        p_retro_serialize = nullptr;
        p_retro_unserialize = nullptr;
    }

    void close_audio() {
        if (g_audio_stream && p_aaudio_close) {
            p_aaudio_close(g_audio_stream);
            g_audio_stream = nullptr;
        }
    }

    bool load_aaudio() {
        if (g_aaudio_lib) return p_aaudio_create != nullptr;
        g_aaudio_lib = dlopen("libaaudio.so", RTLD_LAZY);
        if (!g_aaudio_lib) return false;
        p_aaudio_create = (fn_create_builder)dlsym(g_aaudio_lib, "AAudio_createStreamBuilder");
        p_aaudio_set_rate = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setSampleRate");
        p_aaudio_set_channels = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setChannelCount");
        p_aaudio_set_format = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setFormat");
        p_aaudio_set_perf = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setPerformanceMode");
        p_aaudio_open = (fn_open_stream)dlsym(g_aaudio_lib, "AAudioStreamBuilder_openStream");
        p_aaudio_delete_builder = (fn_delete_builder)dlsym(g_aaudio_lib, "AAudioStreamBuilder_delete");
        p_aaudio_start = (fn_start)dlsym(g_aaudio_lib, "AAudioStream_requestStart");
        p_aaudio_close = (fn_close)dlsym(g_aaudio_lib, "AAudioStream_close");
        p_aaudio_write = (fn_write)dlsym(g_aaudio_lib, "AAudioStream_write");
        return p_aaudio_create && p_aaudio_set_rate && p_aaudio_set_channels &&
               p_aaudio_set_format && p_aaudio_open && p_aaudio_delete_builder &&
               p_aaudio_start && p_aaudio_close && p_aaudio_write;
    }

    void init_audio(double sampleRate) {
        close_audio();
        if (!load_aaudio()) {
            LOGI("AAudio unavailable on this API level; continuing silently");
            return;
        }
        AAudioStreamBuilder *builder = nullptr;
        if (p_aaudio_create(&builder) != AAUDIO_OK_VAL || !builder) return;
        p_aaudio_set_rate(builder, (int32_t)sampleRate);
        p_aaudio_set_channels(builder, 2);
        p_aaudio_set_format(builder, AAUDIO_FORMAT_PCM_I16_VAL);
        if (p_aaudio_set_perf) {
            p_aaudio_set_perf(builder, AAUDIO_PERF_LOW_LATENCY_VAL);
        }
        if (p_aaudio_open(builder, &g_audio_stream) == AAUDIO_OK_VAL && g_audio_stream) {
            p_aaudio_start(g_audio_stream);
        } else {
            g_audio_stream = nullptr;
        }
        p_aaudio_delete_builder(builder);
    }

    void core_log(enum retro_log_level level, const char *fmt, ...) {
        va_list ap;
        va_start(ap, fmt);
        int prio = (level == RETRO_LOG_ERROR) ? ANDROID_LOG_ERROR
                 : (level == RETRO_LOG_WARN) ? ANDROID_LOG_WARN
                 : ANDROID_LOG_INFO;
        __android_log_vprint(prio, "PPSSPP-Core", fmt, ap);
        va_end(ap);
    }

    uintptr_t get_current_fb() { return (uintptr_t)g_fbo; }
    retro_proc_address_t get_proc_addr(const char *sym) {
        return (retro_proc_address_t)eglGetProcAddress(sym);
    }

    void destroy_gl_resources() {
        if (g_fbo) { glDeleteFramebuffers(1, &g_fbo); g_fbo = 0; }
        if (g_fbo_rbo) { glDeleteRenderbuffers(1, &g_fbo_rbo); g_fbo_rbo = 0; }
        if (g_fbo_tex) { glDeleteTextures(1, &g_fbo_tex); g_fbo_tex = 0; }
        if (g_sw_tex) { glDeleteTextures(1, &g_sw_tex); g_sw_tex = 0; }
        if (g_vbo) { glDeleteBuffers(1, &g_vbo); g_vbo = 0; }
        if (g_program) { glDeleteProgram(g_program); g_program = 0; }
    }

    GLuint compile_shader(GLenum type, const char *src) {
        GLuint s = glCreateShader(type);
        if (!s) return 0;
        glShaderSource(s, 1, &src, nullptr);
        glCompileShader(s);
        GLint ok = 0;
        glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
        if (!ok) {
            char log[512] = {};
            glGetShaderInfoLog(s, sizeof(log) - 1, nullptr, log);
            LOGE("Shader compile error: %s", log);
            glDeleteShader(s);
            return 0;
        }
        return s;
    }

    bool build_fbo(int w, int h, bool tryDepth24Stencil8) {
        if (g_fbo) { glDeleteFramebuffers(1, &g_fbo); g_fbo = 0; }
        if (g_fbo_rbo) { glDeleteRenderbuffers(1, &g_fbo_rbo); g_fbo_rbo = 0; }
        if (g_fbo_tex) { glDeleteTextures(1, &g_fbo_tex); g_fbo_tex = 0; }

        GLint filter = g_linear_filter.load() ? GL_LINEAR : GL_NEAREST;

        glGenTextures(1, &g_fbo_tex);
        glBindTexture(GL_TEXTURE_2D, g_fbo_tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        glGenRenderbuffers(1, &g_fbo_rbo);
        glBindRenderbuffer(GL_RENDERBUFFER, g_fbo_rbo);
        GLenum rboFmt = tryDepth24Stencil8 ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT16;
        glRenderbufferStorage(GL_RENDERBUFFER, rboFmt, w, h);

        glGenFramebuffers(1, &g_fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_fbo_tex, 0);
        if (tryDepth24Stencil8) {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, g_fbo_rbo);
        } else {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_fbo_rbo);
        }

        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        if (status == GL_FRAMEBUFFER_COMPLETE) {
            g_active_fbo_w = w;
            g_active_fbo_h = h;
            LOGI("FBO ready: %dx%d (depth24s8=%d)", w, h, tryDepth24Stencil8 ? 1 : 0);
            return true;
        }
        LOGE("FBO incomplete (0x%x) for %dx%d (depth24s8=%d)", status, w, h, tryDepth24Stencil8 ? 1 : 0);
        return false;
    }

    bool setup_gl_resources() {
        destroy_gl_resources();

        const char *verStr = reinterpret_cast<const char*>(glGetString(GL_VERSION));
        g_is_gles3 = (verStr && std::string(verStr).find("ES 3") != std::string::npos);
        LOGI("GL version: %s (GLES3=%d)", verStr ? verStr : "unknown", g_is_gles3 ? 1 : 0);

        // GLES 2.0-compatible GLSL works cleanly on both GLES 2.0 and GLES 3.0+ GPUs!
        const char *vsSrc =
            "attribute vec2 aPos;\n"
            "attribute vec2 aUv;\n"
            "varying vec2 vUv;\n"
            "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vUv = aUv; }\n";
        const char *fsSrc =
            "precision mediump float;\n"
            "varying vec2 vUv;\n"
            "uniform sampler2D uTex;\n"
            "void main() { gl_FragColor = texture2D(uTex, vUv); }\n";

        GLuint vs = compile_shader(GL_VERTEX_SHADER, vsSrc);
        GLuint fs = compile_shader(GL_FRAGMENT_SHADER, fsSrc);
        if (!vs || !fs) {
            if (vs) glDeleteShader(vs);
            if (fs) glDeleteShader(fs);
            g_last_error = "Shader OpenGL gagal dikompilasi di GPU ini.";
            return false;
        }

        g_program = glCreateProgram();
        glAttachShader(g_program, vs);
        glAttachShader(g_program, fs);
        glBindAttribLocation(g_program, 0, "aPos");
        glBindAttribLocation(g_program, 1, "aUv");
        glLinkProgram(g_program);
        glDeleteShader(vs);
        glDeleteShader(fs);

        GLint linked = 0;
        glGetProgramiv(g_program, GL_LINK_STATUS, &linked);
        if (!linked) {
            g_last_error = "Program shader OpenGL gagal di-link.";
            destroy_gl_resources();
            return false;
        }
        g_attr_pos = 0;
        g_attr_uv = 1;
        g_uni_tex = glGetUniformLocation(g_program, "uTex");

        glGenBuffers(1, &g_vbo);

        // Try requested FBO size first, then fall back cleanly for older/low-RAM GPUs
        int reqW = g_fbo_max_w.load();
        int reqH = g_fbo_max_h.load();
        bool fboOk = build_fbo(reqW, reqH, g_is_gles3)
                  || build_fbo(reqW, reqH, false)
                  || build_fbo(960, 544, false)
                  || build_fbo(480, 272, false);
        if (!fboOk) {
            g_last_error = "GPU tidak mendukung framebuffer yang dibutuhkan.";
            destroy_gl_resources();
            return false;
        }

        glGenTextures(1, &g_sw_tex);
        glBindTexture(GL_TEXTURE_2D, g_sw_tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        return true;
    }

    bool env_cb(unsigned cmd, void *data) {
        switch (cmd) {
            case RETRO_ENVIRONMENT_GET_CAN_DUPE:
                if (data) *(bool*)data = true;
                return true;
            case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
                if (data) *(const char**)data = g_system_dir.c_str();
                return true;
            case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
                if (data) *(const char**)data = g_save_dir.c_str();
                return true;
            case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
                if (data) g_pixel_format = *(enum retro_pixel_format*)data;
                return true;
            case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
                if (data) ((struct retro_log_callback*)data)->log = core_log;
                return true;
            case RETRO_ENVIRONMENT_GET_LANGUAGE:
                if (data) *(unsigned*)data = RETRO_LANGUAGE_ENGLISH;
                return true;
            case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
                if (data) *(unsigned*)data = 0;
                return true;
            case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
                if (data) *(bool*)data = g_vars_updated.exchange(false);
                return true;
            case RETRO_ENVIRONMENT_GET_VARIABLE: {
                auto *var = (struct retro_variable*)data;
                if (!var || !var->key) return false;
                auto it = g_vars.find(var->key);
                if (it != g_vars.end()) {
                    var->value = it->second.c_str();
                    return true;
                }
                return false;
            }
            case RETRO_ENVIRONMENT_SET_HW_RENDER: {
                auto *cb = (struct retro_hw_render_callback*)data;
                if (!cb) return false;
                if (cb->context_type == RETRO_HW_CONTEXT_VULKAN) return false;
                if (!g_is_gles3 && cb->context_type == RETRO_HW_CONTEXT_OPENGLES3) return false;
                cb->get_current_framebuffer = get_current_fb;
                cb->get_proc_address = get_proc_addr;
                g_hw_render = *cb;
                return true;
            }
            case RETRO_ENVIRONMENT_SET_MESSAGE: {
                auto *msg = (const struct retro_message*)data;
                if (msg && msg->msg) LOGI("Core: %s", msg->msg);
                return true;
            }
            case RETRO_ENVIRONMENT_SHUTDOWN:
                g_game_loaded = false;
                return true;
            case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
            case RETRO_ENVIRONMENT_SET_VARIABLES:
            case RETRO_ENVIRONMENT_SET_GEOMETRY:
            case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
            case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
            case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
                return true;
            default:
                return false;
        }
    }

    void draw_textured_quad(GLuint tex, float uMax, float vMax, bool flipY) {
        if (g_screen_w <= 0 || g_screen_h <= 0 || !g_program || !g_vbo) return;

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, g_screen_w, g_screen_h);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_SCISSOR_TEST);
        glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);

        int mode = g_aspect_mode.load();
        float targetAspect = (mode == 1) ? (4.0f / 3.0f)
                           : (mode == 2) ? ((float)g_screen_w / (float)g_screen_h)
                           : (16.0f / 9.0f);
        float screenAspect = (float)g_screen_w / (float)g_screen_h;
        float sx = 1.0f, sy = 1.0f;
        if (screenAspect > targetAspect) sx = targetAspect / screenAspect;
        else sy = screenAspect / targetAspect;

        float v0 = flipY ? vMax : 0.0f;
        float v1 = flipY ? 0.0f : vMax;
        float verts[] = {
            -sx, -sy, 0.0f, v0,
             sx, -sy, uMax, v0,
            -sx,  sy, 0.0f, v1,
             sx,  sy, uMax, v1
        };

        GLint filter = g_linear_filter.load() ? GL_LINEAR : GL_NEAREST;
        glUseProgram(g_program);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        if (g_uni_tex >= 0) glUniform1i(g_uni_tex, 0);

        glBindBuffer(GL_ARRAY_BUFFER, g_vbo);
        glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_STREAM_DRAW);
        glEnableVertexAttribArray(g_attr_pos);
        glVertexAttribPointer(g_attr_pos, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void*)0);
        glEnableVertexAttribArray(g_attr_uv);
        glVertexAttribPointer(g_attr_uv, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void*)(2 * sizeof(float)));
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    void video_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
        if (!data || width == 0 || height == 0) return;
        if (data == RETRO_HW_FRAME_BUFFER_VALID) {
            float uMax = (float)width / (float)g_active_fbo_w;
            float vMax = (float)height / (float)g_active_fbo_h;
            if (uMax > 1.0f) uMax = 1.0f;
            if (vMax > 1.0f) vMax = 1.0f;
            draw_textured_quad(g_fbo_tex, uMax, vMax, !g_hw_render.bottom_left_origin);
        } else {
            glBindTexture(GL_TEXTURE_2D, g_sw_tex);
            size_t bpp = (g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888) ? 4 : 2;
            if (g_is_gles3 && pitch > 0) {
                glPixelStorei(GL_UNPACK_ROW_LENGTH, (GLint)(pitch / bpp));
            }
            if (g_pixel_format == RETRO_PIXEL_FORMAT_XRGB8888) {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, data);
            } else {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, width, height, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, data);
            }
            if (g_is_gles3) {
                glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            }
            draw_textured_quad(g_sw_tex, 1.0f, 1.0f, true);
        }
    }

    void audio_sample_cb(int16_t left, int16_t right) {
        if (!g_audio_stream || !p_aaudio_write || g_paused.load()) return;
        int16_t buf[2] = {left, right};
        p_aaudio_write(g_audio_stream, buf, 1, 0);
    }

    size_t audio_batch_cb(const int16_t *data, size_t frames) {
        if (!g_audio_stream || !p_aaudio_write || !data || frames == 0 || g_paused.load()) return frames;
        // Non-blocking write prevents weak CPUs from stalling the video render loop on audio backpressure
        p_aaudio_write(g_audio_stream, data, (int32_t)frames, 0);
        return frames;
    }

    void input_poll_cb() {}

    int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
        if (port != 0) return 0;
        if (device == RETRO_DEVICE_JOYPAD) {
            return (g_buttons.load() & (1u << id)) ? 1 : 0;
        }
        if (device == RETRO_DEVICE_ANALOG && index == RETRO_DEVICE_INDEX_ANALOG_LEFT) {
            return (id == RETRO_DEVICE_ID_ANALOG_X) ? g_analog_x.load() : g_analog_y.load();
        }
        return 0;
    }

    std::string jstring_to_std(JNIEnv *env, jstring s) {
        if (!s) return {};
        const char *c = env->GetStringUTFChars(s, nullptr);
        if (!c) return {};
        std::string out(c);
        env->ReleaseStringUTFChars(s, c);
        return out;
    }

    void shutdown_locked() {
        g_game_loaded = false;
        g_paused = false;
        if (g_hw_render.context_destroy) {
            g_hw_render.context_destroy();
        }
        if (p_retro_unload_game) p_retro_unload_game();
        if (p_retro_deinit) p_retro_deinit();
        close_audio();
        destroy_gl_resources();
        if (g_core_handle) {
            dlclose(g_core_handle);
            g_core_handle = nullptr;
        }
        reset_core_symbols();
        g_hw_render = {};
        g_buttons = 0;
        g_analog_x = 0;
        g_analog_y = 0;
    }
}

extern "C" {

#define RETRO_JNI(ret, name) JNIEXPORT ret JNICALL Java_com_example_nativebridge_LibretroNative_##name

RETRO_JNI(void, configure)(
        JNIEnv *env, jobject, jstring corePath, jstring gamePath, jstring sysDir, jstring saveDir,
        jint aspectMode, jboolean linearFilter) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_core_path = jstring_to_std(env, corePath);
    g_game_path = jstring_to_std(env, gamePath);
    g_system_dir = jstring_to_std(env, sysDir);
    g_save_dir = jstring_to_std(env, saveDir);
    g_aspect_mode = aspectMode;
    g_linear_filter = linearFilter;
    g_last_error.clear();
}

RETRO_JNI(void, setMaxFboSize)(JNIEnv*, jobject, jint width, jint height) {
    int safeW = (width < 480) ? 480 : (width > 1920 ? 1920 : width);
    int safeH = (height < 272) ? 272 : (height > 1088 ? 1088 : height);
    g_fbo_max_w = safeW;
    g_fbo_max_h = safeH;
}

RETRO_JNI(void, updateDisplayOptions)(JNIEnv*, jobject, jint aspectMode, jboolean linearFilter) {
    g_aspect_mode = aspectMode;
    g_linear_filter = linearFilter;
}

RETRO_JNI(void, setCoreVar)(JNIEnv *env, jobject, jstring key, jstring value) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::string k = jstring_to_std(env, key);
    std::string v = jstring_to_std(env, value);
    if (!k.empty()) {
        g_vars[k] = v;
        g_vars_updated = true;
    }
}

RETRO_JNI(jstring, getLastError)(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

RETRO_JNI(jboolean, onSurfaceCreated)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_core_path.empty() || g_game_path.empty()) {
        g_last_error = "Path core atau game kosong.";
        return JNI_FALSE;
    }

    if (!setup_gl_resources()) {
        return JNI_FALSE;
    }

    g_core_handle = dlopen(g_core_path.c_str(), RTLD_LAZY);
    if (!g_core_handle) {
        g_last_error = std::string("dlopen gagal: ") + (dlerror() ? dlerror() : "unknown");
        LOGE("%s", g_last_error.c_str());
        destroy_gl_resources();
        return JNI_FALSE;
    }

    p_retro_init = (void(*)())dlsym(g_core_handle, "retro_init");
    p_retro_deinit = (void(*)())dlsym(g_core_handle, "retro_deinit");
    p_retro_reset = (void(*)())dlsym(g_core_handle, "retro_reset");
    p_retro_set_environment = (void(*)(retro_environment_t))dlsym(g_core_handle, "retro_set_environment");
    p_retro_set_video_refresh = (void(*)(retro_video_refresh_t))dlsym(g_core_handle, "retro_set_video_refresh");
    p_retro_set_audio_sample = (void(*)(retro_audio_sample_t))dlsym(g_core_handle, "retro_set_audio_sample");
    p_retro_set_audio_sample_batch = (void(*)(retro_audio_sample_batch_t))dlsym(g_core_handle, "retro_set_audio_sample_batch");
    p_retro_set_input_poll = (void(*)(retro_input_poll_t))dlsym(g_core_handle, "retro_set_input_poll");
    p_retro_set_input_state = (void(*)(retro_input_state_t))dlsym(g_core_handle, "retro_set_input_state");
    p_retro_get_system_av_info = (void(*)(struct retro_system_av_info*))dlsym(g_core_handle, "retro_get_system_av_info");
    p_retro_load_game = (bool(*)(const struct retro_game_info*))dlsym(g_core_handle, "retro_load_game");
    p_retro_unload_game = (void(*)())dlsym(g_core_handle, "retro_unload_game");
    p_retro_run = (void(*)())dlsym(g_core_handle, "retro_run");
    p_retro_serialize_size = (size_t(*)())dlsym(g_core_handle, "retro_serialize_size");
    p_retro_serialize = (bool(*)(void*, size_t))dlsym(g_core_handle, "retro_serialize");
    p_retro_unserialize = (bool(*)(const void*, size_t))dlsym(g_core_handle, "retro_unserialize");

    if (!p_retro_init || !p_retro_set_environment || !p_retro_set_video_refresh ||
        !p_retro_set_audio_sample || !p_retro_set_audio_sample_batch ||
        !p_retro_set_input_poll || !p_retro_set_input_state ||
        !p_retro_load_game || !p_retro_run) {
        g_last_error = "Simbol Libretro tidak lengkap di libppsspp_libretro.so.";
        LOGE("%s", g_last_error.c_str());
        shutdown_locked();
        return JNI_FALSE;
    }

    p_retro_set_environment(env_cb);
    p_retro_set_video_refresh(video_cb);
    p_retro_set_audio_sample(audio_sample_cb);
    p_retro_set_audio_sample_batch(audio_batch_cb);
    p_retro_set_input_poll(input_poll_cb);
    p_retro_set_input_state(input_state_cb);

    p_retro_init();

    struct retro_game_info info = {};
    info.path = g_game_path.c_str();
    if (!p_retro_load_game(&info)) {
        g_last_error = "Gagal membuka ISO/CSO: " + g_game_path;
        LOGE("%s", g_last_error.c_str());
        shutdown_locked();
        return JNI_FALSE;
    }

    double sampleRate = 44100.0;
    if (p_retro_get_system_av_info) {
        struct retro_system_av_info av = {};
        p_retro_get_system_av_info(&av);
        if (av.timing.sample_rate > 8000.0) sampleRate = av.timing.sample_rate;
    }
    init_audio(sampleRate);

    if (g_hw_render.context_reset) {
        g_hw_render.context_reset();
    }
    g_game_loaded = true;
    return JNI_TRUE;
}

RETRO_JNI(void, onSurfaceChanged)(JNIEnv*, jobject, jint w, jint h) {
    g_screen_w = w;
    g_screen_h = h;
}

RETRO_JNI(void, onDrawFrame)(JNIEnv*, jobject) {
    if (!g_game_loaded.load() || !p_retro_run || g_paused.load()) return;
    glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
    p_retro_run();
}

RETRO_JNI(void, setPaused)(JNIEnv*, jobject, jboolean paused) {
    g_paused = paused;
}

RETRO_JNI(void, resetGame)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_game_loaded.load() && p_retro_reset) {
        p_retro_reset();
    }
}

RETRO_JNI(jboolean, saveState)(JNIEnv *env, jobject, jstring statePath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_game_loaded.load() || !p_retro_serialize_size || !p_retro_serialize) return JNI_FALSE;
    size_t sz = p_retro_serialize_size();
    if (sz == 0) return JNI_FALSE;
    std::vector<uint8_t> buf(sz);
    if (!p_retro_serialize(buf.data(), sz)) return JNI_FALSE;
    std::string path = jstring_to_std(env, statePath);
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out.is_open()) return JNI_FALSE;
    out.write(reinterpret_cast<const char*>(buf.data()), (std::streamsize)sz);
    return out.good() ? JNI_TRUE : JNI_FALSE;
}

RETRO_JNI(jboolean, loadState)(JNIEnv *env, jobject, jstring statePath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_game_loaded.load() || !p_retro_unserialize) return JNI_FALSE;
    std::string path = jstring_to_std(env, statePath);
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in.is_open()) return JNI_FALSE;
    std::streamsize sz = in.tellg();
    if (sz <= 0) return JNI_FALSE;
    in.seekg(0, std::ios::beg);
    std::vector<uint8_t> buf((size_t)sz);
    if (!in.read(reinterpret_cast<char*>(buf.data()), sz)) return JNI_FALSE;
    return p_retro_unserialize(buf.data(), (size_t)sz) ? JNI_TRUE : JNI_FALSE;
}

RETRO_JNI(void, setButton)(JNIEnv*, jobject, jint id, jboolean pressed) {
    if (id < 0 || id >= 32) return;
    uint32_t cur = g_buttons.load();
    while (!g_buttons.compare_exchange_weak(cur, pressed ? (cur | (1u << id)) : (cur & ~(1u << id)))) {}
}

RETRO_JNI(void, setAnalog)(JNIEnv*, jobject, jint x, jint y) {
    g_analog_x = (int16_t)x;
    g_analog_y = (int16_t)y;
}

RETRO_JNI(void, shutdown)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    shutdown_locked();
}

}
