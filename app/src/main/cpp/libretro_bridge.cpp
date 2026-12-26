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
#include <cctype>
#include <cmath>
#include <cstring>
#include <fstream>
#include <algorithm>
#include <chrono>
#include "libretro.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RetroBridge", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RetroBridge", __VA_ARGS__)

namespace {
    // -------------------------------------------------------------------------
    // Low-latency lock-free SPSC stereo PCM ring buffer (~17-69 ms @ 44.1 kHz)
    // High-water catch-up crossfades cleanly so delay never accumulates while
    // keeping audio completely crackle-free on MediaTek / Mali devices.
    // -------------------------------------------------------------------------
    constexpr size_t AUDIO_RING_FRAMES = 8192;          // Must be power of 2 (~185 ms hard cap)
    constexpr size_t AUDIO_RING_MASK = AUDIO_RING_FRAMES - 1;
    constexpr size_t AUDIO_PREBUFFER_FRAMES = 768;      // ~17 ms cushion before starting drain
    constexpr size_t AUDIO_TARGET_FRAMES = 1536;        // ~35 ms target after catch-up
    constexpr size_t AUDIO_MAX_LATENCY_FRAMES = 3072;   // ~70 ms high-water mark before smooth catch-up
    constexpr size_t AUDIO_CROSSFADE_FRAMES = 64;       // ~1.4 ms click-free blend on catch-up

    int16_t g_audio_ring[AUDIO_RING_FRAMES * 2];
    std::atomic<size_t> g_ring_write{0};
    std::atomic<size_t> g_ring_read{0};
    std::atomic<bool> g_audio_primed{false};
    std::atomic<bool> g_ring_reset_req{false};
    int16_t g_last_l = 0;
    int16_t g_last_r = 0;

    inline size_t ring_available_read() {
        return g_ring_write.load(std::memory_order_acquire) - g_ring_read.load(std::memory_order_relaxed);
    }

    inline size_t ring_available_write() {
        return AUDIO_RING_FRAMES - (g_ring_write.load(std::memory_order_relaxed) - g_ring_read.load(std::memory_order_acquire));
    }

    inline void ring_reset_hard() {
        g_ring_read.store(0, std::memory_order_relaxed);
        g_ring_write.store(0, std::memory_order_release);
        g_audio_primed.store(false, std::memory_order_release);
        g_ring_reset_req.store(false, std::memory_order_release);
        g_last_l = 0;
        g_last_r = 0;
    }

    inline void ring_reset() {
        g_audio_primed.store(false, std::memory_order_release);
        g_ring_reset_req.store(true, std::memory_order_release);
    }

    inline void ring_push(const int16_t *frames_data, size_t frames) {
        if (!frames_data || frames == 0) return;
        size_t free_space = ring_available_write();
        if (free_space == 0) return;
        if (frames > free_space) {
            // Keep newest frames if producer bursts ahead slightly
            size_t drop = frames - free_space;
            if (drop >= frames) return;
            frames_data += drop * 2;
            frames = free_space;
        }
        size_t w = g_ring_write.load(std::memory_order_relaxed);
        for (size_t i = 0; i < frames; ++i) {
            size_t idx = ((w + i) & AUDIO_RING_MASK) * 2;
            g_audio_ring[idx] = frames_data[i * 2];
            g_audio_ring[idx + 1] = frames_data[i * 2 + 1];
        }
        g_ring_write.store(w + frames, std::memory_order_release);
    }

    // -------------------------------------------------------------------------
    // Dynamic AAudio bindings (API 26+ callback mode; builds cleanly on minSdk 24)
    // -------------------------------------------------------------------------
    struct AAudioStream;
    struct AAudioStreamBuilder;
    constexpr int32_t AAUDIO_OK_VAL = 0;
    constexpr int32_t AAUDIO_FORMAT_PCM_I16_VAL = 1;
    constexpr int32_t AAUDIO_PERF_NONE_VAL = 10;
    constexpr int32_t AAUDIO_CALLBACK_RESULT_CONTINUE_VAL = 0;

    using aaudio_data_cb_t = int32_t (*)(AAudioStream*, void*, void*, int32_t);
    using fn_create_builder = int32_t (*)(AAudioStreamBuilder**);
    using fn_set_i32 = void (*)(AAudioStreamBuilder*, int32_t);
    using fn_set_data_cb = void (*)(AAudioStreamBuilder*, aaudio_data_cb_t, void*);
    using fn_open_stream = int32_t (*)(AAudioStreamBuilder*, AAudioStream**);
    using fn_delete_builder = int32_t (*)(AAudioStreamBuilder*);
    using fn_start = int32_t (*)(AAudioStream*);
    using fn_close = int32_t (*)(AAudioStream*);
    using fn_get_i32 = int32_t (*)(AAudioStream*);
    using fn_set_stream_i32 = int32_t (*)(AAudioStream*, int32_t);

    void *g_aaudio_lib = nullptr;
    AAudioStream *g_audio_stream = nullptr;
    fn_create_builder p_aaudio_create = nullptr;
    fn_set_i32 p_aaudio_set_rate = nullptr;
    fn_set_i32 p_aaudio_set_channels = nullptr;
    fn_set_i32 p_aaudio_set_format = nullptr;
    fn_set_i32 p_aaudio_set_perf = nullptr;
    fn_set_i32 p_aaudio_set_capacity = nullptr;
    fn_set_data_cb p_aaudio_set_data_cb = nullptr;
    fn_open_stream p_aaudio_open = nullptr;
    fn_delete_builder p_aaudio_delete_builder = nullptr;
    fn_start p_aaudio_start = nullptr;
    fn_close p_aaudio_close = nullptr;
    fn_get_i32 p_aaudio_get_rate = nullptr;
    fn_get_i32 p_aaudio_get_burst = nullptr;
    fn_set_stream_i32 p_aaudio_set_buf_size = nullptr;

    std::atomic<bool> g_paused{false};

    int32_t aaudio_data_callback(AAudioStream*, void*, void *audioData, int32_t numFrames) {
        auto *out = static_cast<int16_t*>(audioData);
        if (!out || numFrames <= 0) return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;

        if (g_ring_reset_req.exchange(false, std::memory_order_acq_rel)) {
            g_ring_read.store(g_ring_write.load(std::memory_order_acquire), std::memory_order_release);
            g_audio_primed.store(false, std::memory_order_release);
            g_last_l = 0;
            g_last_r = 0;
            std::memset(out, 0, (size_t)numFrames * 2 * sizeof(int16_t));
            return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
        }

        if (g_paused.load(std::memory_order_relaxed)) {
            // Smooth fade to silence on pause
            for (int32_t i = 0; i < numFrames; ++i) {
                g_last_l = (int16_t)((g_last_l * 15) / 16);
                g_last_r = (int16_t)((g_last_r * 15) / 16);
                out[i * 2] = g_last_l;
                out[i * 2 + 1] = g_last_r;
            }
            return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
        }

        size_t avail = ring_available_read();
        if (!g_audio_primed.load(std::memory_order_acquire)) {
            if (avail < AUDIO_PREBUFFER_FRAMES) {
                std::memset(out, 0, (size_t)numFrames * 2 * sizeof(int16_t));
                g_last_l = 0;
                g_last_r = 0;
                return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
            }
            g_audio_primed.store(true, std::memory_order_release);
        }

        size_t r = g_ring_read.load(std::memory_order_relaxed);
        bool did_catchup = false;
        int16_t fade_l = g_last_l;
        int16_t fade_r = g_last_r;
        if (avail > AUDIO_MAX_LATENCY_FRAMES) {
            // Smoothly skip oldest backlog inside the audio thread (SPSC-safe) so latency stays low
            size_t skip = avail - AUDIO_TARGET_FRAMES;
            r += skip;
            avail -= skip;
            did_catchup = true;
        }

        size_t to_read = std::min(avail, (size_t)numFrames);
        for (size_t i = 0; i < to_read; ++i) {
            size_t idx = ((r + i) & AUDIO_RING_MASK) * 2;
            int16_t sl = g_audio_ring[idx];
            int16_t sr = g_audio_ring[idx + 1];
            if (did_catchup && i < AUDIO_CROSSFADE_FRAMES) {
                int32_t w_new = (int32_t)(i + 1);
                int32_t w_old = (int32_t)AUDIO_CROSSFADE_FRAMES - w_new;
                sl = (int16_t)((fade_l * w_old + sl * w_new) / (int32_t)AUDIO_CROSSFADE_FRAMES);
                sr = (int16_t)((fade_r * w_old + sr * w_new) / (int32_t)AUDIO_CROSSFADE_FRAMES);
            }
            g_last_l = sl;
            g_last_r = sr;
            out[i * 2] = sl;
            out[i * 2 + 1] = sr;
        }
        g_ring_read.store(r + to_read, std::memory_order_release);

        if (to_read < (size_t)numFrames) {
            // Soft exponential fade-out on underrun prevents harsh pop/static ("gremesek")
            for (size_t i = to_read; i < (size_t)numFrames; ++i) {
                g_last_l = (int16_t)((g_last_l * 31) / 32);
                g_last_r = (int16_t)((g_last_r * 31) / 32);
                out[i * 2] = g_last_l;
                out[i * 2 + 1] = g_last_r;
            }
            // Wait to re-prime cleanly if completely starved
            if (to_read == 0) {
                g_audio_primed.store(false, std::memory_order_release);
            }
        }
        return AAUDIO_CALLBACK_RESULT_CONTINUE_VAL;
    }

    void close_audio() {
        if (g_audio_stream && p_aaudio_close) {
            p_aaudio_close(g_audio_stream);
            g_audio_stream = nullptr;
        }
        ring_reset_hard();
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
        p_aaudio_set_capacity = (fn_set_i32)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setBufferCapacityInFrames");
        p_aaudio_set_data_cb = (fn_set_data_cb)dlsym(g_aaudio_lib, "AAudioStreamBuilder_setDataCallback");
        p_aaudio_open = (fn_open_stream)dlsym(g_aaudio_lib, "AAudioStreamBuilder_openStream");
        p_aaudio_delete_builder = (fn_delete_builder)dlsym(g_aaudio_lib, "AAudioStreamBuilder_delete");
        p_aaudio_start = (fn_start)dlsym(g_aaudio_lib, "AAudioStream_requestStart");
        p_aaudio_close = (fn_close)dlsym(g_aaudio_lib, "AAudioStream_close");
        p_aaudio_get_rate = (fn_get_i32)dlsym(g_aaudio_lib, "AAudioStream_getSampleRate");
        p_aaudio_get_burst = (fn_get_i32)dlsym(g_aaudio_lib, "AAudioStream_getFramesPerBurst");
        p_aaudio_set_buf_size = (fn_set_stream_i32)dlsym(g_aaudio_lib, "AAudioStream_setBufferSizeInFrames");
        return p_aaudio_create && p_aaudio_set_rate && p_aaudio_set_channels &&
               p_aaudio_set_format && p_aaudio_set_data_cb && p_aaudio_open &&
               p_aaudio_delete_builder && p_aaudio_start && p_aaudio_close;
    }

    void init_audio(double sampleRate) {
        close_audio();
        ring_reset_hard();
        if (!load_aaudio()) {
            LOGI("AAudio unavailable on this API level; continuing muted");
            return;
        }
        AAudioStreamBuilder *builder = nullptr;
        if (p_aaudio_create(&builder) != AAUDIO_OK_VAL || !builder) return;
        int32_t targetRate = (sampleRate >= 16000.0 && sampleRate <= 96000.0) ? (int32_t)sampleRate : 44100;
        p_aaudio_set_rate(builder, targetRate);
        p_aaudio_set_channels(builder, 2);
        p_aaudio_set_format(builder, AAUDIO_FORMAT_PCM_I16_VAL);
        // Keep PERFORMANCE_MODE_NONE for crackle-free stability, then tighten bufferSize to ~2x burst
        if (p_aaudio_set_perf) p_aaudio_set_perf(builder, AAUDIO_PERF_NONE_VAL);
        if (p_aaudio_set_capacity) p_aaudio_set_capacity(builder, 2048);
        p_aaudio_set_data_cb(builder, aaudio_data_callback, nullptr);

        if (p_aaudio_open(builder, &g_audio_stream) == AAUDIO_OK_VAL && g_audio_stream) {
            int32_t burst = p_aaudio_get_burst ? p_aaudio_get_burst(g_audio_stream) : 256;
            if (p_aaudio_set_buf_size && burst > 0) {
                int32_t desired = std::min(1536, std::max(512, burst * 2));
                p_aaudio_set_buf_size(g_audio_stream, desired);
            }
            int32_t actualRate = p_aaudio_get_rate ? p_aaudio_get_rate(g_audio_stream) : targetRate;
            LOGI("AAudio low-latency callback opened: req=%dHz actual=%dHz burst=%d", targetRate, actualRate, burst);
            p_aaudio_start(g_audio_stream);
        } else {
            LOGE("AAudio openStream failed");
            g_audio_stream = nullptr;
        }
        p_aaudio_delete_builder(builder);
    }

    // -------------------------------------------------------------------------
    // Core function pointers & state
    // -------------------------------------------------------------------------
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
    std::unordered_map<std::string, std::vector<std::string>> g_allowed_values;
    std::mutex g_mutex;

    retro_hw_render_callback g_hw_render = {};
    enum retro_pixel_format g_pixel_format = RETRO_PIXEL_FORMAT_RGB565;

    std::atomic<uint32_t> g_buttons{0};
    std::atomic<int16_t> g_analog_x{0};
    std::atomic<int16_t> g_analog_y{0};
    std::atomic<bool> g_game_loaded{false};
    std::atomic<bool> g_vars_updated{false};
    std::atomic<int> g_aspect_mode{0};
    std::atomic<bool> g_linear_filter{true};
    std::atomic<int> g_fbo_max_w{480};
    std::atomic<int> g_fbo_max_h{272};
    std::atomic<int> g_target_fps{0};         // 0=Auto (Sesuaikan), 30, 45, 60
    std::atomic<float> g_display_hz{60.0f};
    std::atomic<bool> g_swap_interval_dirty{true};
    std::atomic<bool> g_target_fps_dirty{true};
    std::atomic<int> g_base_frameskip{2};
    std::atomic<bool> g_base_auto_fs{true};
    std::atomic<int> g_rendered_frames{0};

    int g_screen_w = 1280, g_screen_h = 720;
    int g_active_fbo_w = 480, g_active_fbo_h = 272;
    bool g_is_gles3 = true;
    bool g_fbo_depth24s8 = false;

    GLuint g_fbo = 0, g_fbo_tex = 0, g_fbo_rbo = 0;
    GLuint g_sw_tex = 0;
    GLuint g_program = 0, g_vbo = 0;
    GLint g_attr_pos = 0, g_attr_uv = 1, g_uni_tex = -1;

    // Cached quad draw parameters to eliminate redundant glBufferData/glTexParameteri every frame
    float g_cached_u = -1.f, g_cached_v = -1.f;
    int g_cached_w = -1, g_cached_h = -1, g_cached_aspect = -1;
    bool g_cached_flip = false;
    GLuint g_cached_tex = 0;
    bool g_cached_filter = true;

    // Last valid frame metadata for zero-flicker re-presentation when frameskip skips drawing
    bool g_has_valid_frame = false;
    bool g_last_is_hw = true;
    float g_last_u_max = 1.0f;
    float g_last_v_max = 1.0f;
    bool g_last_flip_y = true;
    bool g_suppress_present = false;
    bool g_presented_this_call = false;

    // GL-thread pacing & adaptive crowded-scene governor state
    constexpr int64_t PSP_EMU_TICK_NS = 16683350LL; // ~59.94 Hz PSP native timing
    int g_active_swap_interval = 1;
    bool g_clock_ready = false;
    std::chrono::steady_clock::time_point g_last_tick_time{};
    std::chrono::steady_clock::time_point g_last_gov_change{};
    int64_t g_tick_accum_ns = 0;
    double g_run_ms_ema = 10.0;
    int g_gov_frameskip = 2;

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

    std::string to_lower(std::string s) {
        std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return (char)std::tolower(c); });
        return s;
    }

    std::string trim(const std::string &s) {
        size_t a = s.find_first_not_of(" \t\r\n");
        if (a == std::string::npos) return {};
        size_t b = s.find_last_not_of(" \t\r\n");
        return s.substr(a, b - a + 1);
    }

    // Matches our requested core option value case-insensitively (and by prefix) against
    // the exact allowed values advertised by the downloaded libppsspp_libretro.so build.
    // This guarantees e.g. "jit" matches "JIT" or "jit" and never silently falls back to Interpreter!
    void resolve_variable_against_allowed(const std::string &key, const std::vector<std::string> &allowed) {
        if (allowed.empty()) return;
        auto it = g_vars.find(key);
        if (it == g_vars.end()) {
            // Seed with core's advertised default
            g_vars[key] = allowed[0];
            return;
        }
        std::string reqLow = to_lower(trim(it->second));
        // 1. Exact case-insensitive match
        for (const auto &opt : allowed) {
            if (to_lower(opt) == reqLow) {
                it->second = opt;
                return;
            }
        }
        // 2. Prefix match (e.g. "fast" -> "Fast (lag on slow storage)", "jit" -> "JIT")
        for (const auto &opt : allowed) {
            std::string ol = to_lower(opt);
            if (!reqLow.empty() && ol.rfind(reqLow, 0) == 0) {
                LOGI("CoreVar prefix match %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                it->second = opt;
                return;
            }
        }
        // 3. Substring match for friendly aliases (e.g. "skip" -> "Skip buffer effects", "nonbuffered")
        for (const auto &opt : allowed) {
            std::string ol = to_lower(opt);
            if (!reqLow.empty() && ol.find(reqLow) != std::string::npos) {
                LOGI("CoreVar contains match %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                it->second = opt;
                return;
            }
        }
        // 4. Cross-version PPSSPP rendering mode alias ("nonbuffered" <-> "Skip buffer effects")
        if (reqLow == "nonbuffered" || reqLow == "skip") {
            for (const auto &opt : allowed) {
                std::string ol = to_lower(opt);
                if (ol.find("skip") != std::string::npos || ol.find("non") != std::string::npos) {
                    LOGI("CoreVar alias match %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                    it->second = opt;
                    return;
                }
            }
        }
        // 5. Cross-version alias for boolean/readback flags (e.g. "skip" <-> "enabled" <-> "yes")
        if (key == "ppsspp_skip_gpu_readbacks" && (reqLow == "skip" || reqLow == "enabled")) {
            for (const auto &opt : allowed) {
                std::string ol = to_lower(opt);
                if (ol.find("skip") != std::string::npos || ol == "enabled" || ol == "yes" || ol.find("no") != std::string::npos) {
                    LOGI("CoreVar readback alias %s: '%s' -> '%s'", key.c_str(), it->second.c_str(), opt.c_str());
                    it->second = opt;
                    return;
                }
            }
        }
        LOGI("CoreVar unmatched %s='%s', keeping core default '%s'", key.c_str(), it->second.c_str(), allowed[0].c_str());
        it->second = allowed[0];
    }

    void parse_set_variables(const struct retro_variable *vars) {
        if (!vars) return;
        for (const struct retro_variable *v = vars; v->key != nullptr; ++v) {
            if (!v->value) continue;
            std::string raw(v->value);
            size_t semi = raw.find(';');
            if (semi == std::string::npos) continue;
            std::string optsStr = raw.substr(semi + 1);
            std::vector<std::string> allowed;
            size_t start = 0;
            while (start <= optsStr.size()) {
                size_t pipe = optsStr.find('|', start);
                std::string token = (pipe == std::string::npos)
                    ? optsStr.substr(start)
                    : optsStr.substr(start, pipe - start);
                token = trim(token);
                if (!token.empty()) allowed.push_back(token);
                if (pipe == std::string::npos) break;
                start = pipe + 1;
            }
            if (!allowed.empty()) {
                std::string key(v->key);
                g_allowed_values[key] = allowed;
                resolve_variable_against_allowed(key, allowed);
                auto chosen = g_vars.find(key);
                LOGI("CoreOpt %s = '%s'", key.c_str(), chosen != g_vars.end() ? chosen->second.c_str() : "");
            }
        }
        g_vars_updated = true;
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
        g_cached_tex = 0;
        g_cached_w = -1;
        g_cached_h = -1;
        g_has_valid_frame = false;
    }

    void set_core_var_resolved_locked(const std::string &key, const std::string &val) {
        g_vars[key] = val;
        auto it = g_allowed_values.find(key);
        if (it != g_allowed_values.end()) {
            resolve_variable_against_allowed(key, it->second);
        }
        g_vars_updated = true;
    }

    int compute_desired_swap_interval(int targetFps, float displayHz) {
        if (targetFps == 30) {
            if (displayHz >= 110.0f && displayHz <= 130.0f) return 4;
            if (displayHz >= 85.0f && displayHz <= 95.0f) return 3;
            if (displayHz >= 55.0f && displayHz <= 65.0f) return 2;
        } else if (targetFps == 45) {
            if (displayHz >= 85.0f && displayHz <= 95.0f) return 2;
        } else if (targetFps == 60 || targetFps == 0) {
            if (displayHz >= 110.0f && displayHz <= 130.0f) return 2;
        }
        return 1;
    }

    void apply_target_fps_vars_locked() {
        int target = g_target_fps.load(std::memory_order_relaxed);
        set_core_var_resolved_locked("ppsspp_frameskiptype", "number of frames");
        if (target == 30) {
            g_gov_frameskip = 1;
            set_core_var_resolved_locked("ppsspp_frameskip", "1");
            set_core_var_resolved_locked("ppsspp_auto_frameskip", "disabled");
        } else if (target == 45) {
            g_gov_frameskip = 2;
            set_core_var_resolved_locked("ppsspp_frameskip", "2");
            set_core_var_resolved_locked("ppsspp_auto_frameskip", "enabled");
        } else if (target == 60) {
            g_gov_frameskip = 2;
            set_core_var_resolved_locked("ppsspp_frameskip", "2");
            set_core_var_resolved_locked("ppsspp_auto_frameskip", "enabled");
        } else {
            // Auto (Sesuaikan): respect user frameskip while allowing up to 2+ skips in heavy crowds
            bool autoOn = g_base_auto_fs.load(std::memory_order_relaxed);
            int baseFs = g_base_frameskip.load(std::memory_order_relaxed);
            int effFs = autoOn ? std::max(2, baseFs) : baseFs;
            g_gov_frameskip = effFs;
            set_core_var_resolved_locked("ppsspp_frameskip", std::to_string(effFs));
            set_core_var_resolved_locked("ppsspp_auto_frameskip", autoOn ? "enabled" : "disabled");
        }
        g_last_gov_change = std::chrono::steady_clock::now();
        LOGI("Target FPS applied: target=%dHz, frameskip=%d", target, g_gov_frameskip);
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
            g_fbo_depth24s8 = tryDepth24Stencil8;
            g_cached_filter = g_linear_filter.load();
            LOGI("FBO ready: %dx%d (depth24s8=%d)", w, h, tryDepth24Stencil8 ? 1 : 0);
            return true;
        }
        return false;
    }

    bool setup_gl_resources() {
        destroy_gl_resources();

        const char *verStr = reinterpret_cast<const char*>(glGetString(GL_VERSION));
        g_is_gles3 = (verStr && std::string(verStr).find("ES 3") != std::string::npos);
        LOGI("GL version: %s (GLES3=%d)", verStr ? verStr : "unknown", g_is_gles3 ? 1 : 0);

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

        // Allocate FBO matched tightly to actual game resolution to minimize Mali-G57 TBDR bandwidth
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
                if (data) *(unsigned*)data = 0; // Forces v0 retro_variable so our smart matcher handles all options cleanly
                return true;
            case RETRO_ENVIRONMENT_SET_VARIABLES:
                parse_set_variables(static_cast<const struct retro_variable*>(data));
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

        int mode = g_aspect_mode.load(std::memory_order_relaxed);
        bool lin = g_linear_filter.load(std::memory_order_relaxed);

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, g_screen_w, g_screen_h);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_STENCIL_TEST);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_DITHER);
        // Fullscreen mode covers 100% of pixels — skipping glClear halves screen DDR writes on Mali TBDR
        if (mode != 2) {
            glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            glClear(GL_COLOR_BUFFER_BIT);
        }

        glUseProgram(g_program);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, tex);
        if (tex != g_cached_tex || lin != g_cached_filter) {
            GLint filter = lin ? GL_LINEAR : GL_NEAREST;
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
            g_cached_tex = tex;
            g_cached_filter = lin;
        }
        if (g_uni_tex >= 0) glUniform1i(g_uni_tex, 0);

        glBindBuffer(GL_ARRAY_BUFFER, g_vbo);
        if (g_screen_w != g_cached_w || g_screen_h != g_cached_h ||
            mode != g_cached_aspect || flipY != g_cached_flip ||
            std::fabs(uMax - g_cached_u) > 0.0001f || std::fabs(vMax - g_cached_v) > 0.0001f) {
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
            glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_STATIC_DRAW);
            g_cached_w = g_screen_w;
            g_cached_h = g_screen_h;
            g_cached_aspect = mode;
            g_cached_flip = flipY;
            g_cached_u = uMax;
            g_cached_v = vMax;
        }

        glEnableVertexAttribArray(g_attr_pos);
        glVertexAttribPointer(g_attr_pos, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void*)0);
        glEnableVertexAttribArray(g_attr_uv);
        glVertexAttribPointer(g_attr_uv, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), (void*)(2 * sizeof(float)));
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    void present_cached_frame() {
        if (!g_has_valid_frame) return;
        GLuint tex = g_last_is_hw ? g_fbo_tex : g_sw_tex;
        if (!tex) return;
        draw_textured_quad(tex, g_last_u_max, g_last_v_max, g_last_flip_y);
        g_presented_this_call = true;
    }

    void video_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
        if (!data || width == 0 || height == 0) {
            // Duplicate / skipped frame: re-present cached frame on final tick to prevent triple-buffer flicker
            if (!g_suppress_present) {
                present_cached_frame();
            }
            return;
        }
        if (data == RETRO_HW_FRAME_BUFFER_VALID) {
            float uMax = (float)width / (float)g_active_fbo_w;
            float vMax = (float)height / (float)g_active_fbo_h;
            if (uMax > 1.0f) uMax = 1.0f;
            if (vMax > 1.0f) vMax = 1.0f;
            g_has_valid_frame = true;
            g_last_is_hw = true;
            g_last_u_max = uMax;
            g_last_v_max = vMax;
            g_last_flip_y = !g_hw_render.bottom_left_origin;
            g_rendered_frames.fetch_add(1, std::memory_order_relaxed);
            // Discard temporary depth/stencil tiles BEFORE switching to framebuffer 0 so TBDR GPUs (Mali/Adreno/PowerVR) never flush them to DDR RAM
            if (g_is_gles3 && g_fbo) {
                GLenum att = g_fbo_depth24s8 ? GL_DEPTH_STENCIL_ATTACHMENT : GL_DEPTH_ATTACHMENT;
                glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
                glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, &att);
            }
            if (!g_suppress_present) {
                draw_textured_quad(g_fbo_tex, uMax, vMax, g_last_flip_y);
                g_presented_this_call = true;
            }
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
            g_has_valid_frame = true;
            g_last_is_hw = false;
            g_last_u_max = 1.0f;
            g_last_v_max = 1.0f;
            g_last_flip_y = true;
            g_rendered_frames.fetch_add(1, std::memory_order_relaxed);
            if (!g_suppress_present) {
                draw_textured_quad(g_sw_tex, 1.0f, 1.0f, true);
                g_presented_this_call = true;
            }
        }
    }

    void audio_sample_cb(int16_t left, int16_t right) {
        if (g_paused.load(std::memory_order_relaxed)) return;
        int16_t buf[2] = {left, right};
        ring_push(buf, 1);
    }

    size_t audio_batch_cb(const int16_t *data, size_t frames) {
        if (!data || frames == 0 || g_paused.load(std::memory_order_relaxed)) return frames;
        ring_push(data, frames);
        return frames;
    }

    void input_poll_cb() {}

    int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
        if (port != 0) return 0;
        if (device == RETRO_DEVICE_JOYPAD) {
            return (g_buttons.load(std::memory_order_relaxed) & (1u << id)) ? 1 : 0;
        }
        if (device == RETRO_DEVICE_ANALOG && index == RETRO_DEVICE_INDEX_ANALOG_LEFT) {
            return (id == RETRO_DEVICE_ID_ANALOG_X)
                ? g_analog_x.load(std::memory_order_relaxed)
                : g_analog_y.load(std::memory_order_relaxed);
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
        close_audio();
        if (g_hw_render.context_destroy) {
            g_hw_render.context_destroy();
        }
        if (p_retro_unload_game) p_retro_unload_game();
        if (p_retro_deinit) p_retro_deinit();
        destroy_gl_resources();
        if (g_core_handle) {
            dlclose(g_core_handle);
            g_core_handle = nullptr;
        }
        reset_core_symbols();
        g_allowed_values.clear();
        g_hw_render = {};
        g_buttons = 0;
        g_analog_x = 0;
        g_analog_y = 0;
        g_clock_ready = false;
        g_tick_accum_ns = 0;
        g_rendered_frames = 0;
        g_has_valid_frame = false;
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
    g_vars.clear();
    g_allowed_values.clear();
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

RETRO_JNI(void, setTargetFps)(JNIEnv*, jobject, jint targetFps, jfloat displayHz) {
    int safeFps = (targetFps == 30 || targetFps == 45 || targetFps == 60) ? targetFps : 0;
    float safeHz = (displayHz >= 40.0f && displayHz <= 240.0f) ? displayHz : 60.0f;
    g_target_fps.store(safeFps, std::memory_order_relaxed);
    g_display_hz.store(safeHz, std::memory_order_relaxed);
    g_swap_interval_dirty.store(true, std::memory_order_release);
    g_target_fps_dirty.store(true, std::memory_order_release);
}

RETRO_JNI(void, setBaseFrameskip)(JNIEnv*, jobject, jint maxFrameskip, jboolean autoEnabled) {
    int safeFs = (maxFrameskip < 0) ? 0 : (maxFrameskip > 4 ? 4 : maxFrameskip);
    g_base_frameskip.store(safeFs, std::memory_order_relaxed);
    g_base_auto_fs.store(autoEnabled, std::memory_order_relaxed);
    g_target_fps_dirty.store(true, std::memory_order_release);
}

RETRO_JNI(jint, getRenderedFrameCount)(JNIEnv*, jobject) {
    return (jint)g_rendered_frames.load(std::memory_order_relaxed);
}

RETRO_JNI(void, setCoreVar)(JNIEnv *env, jobject, jstring key, jstring value) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::string k = jstring_to_std(env, key);
    std::string v = jstring_to_std(env, value);
    if (!k.empty()) {
        g_vars[k] = v;
        auto it = g_allowed_values.find(k);
        if (it != g_allowed_values.end()) {
            resolve_variable_against_allowed(k, it->second);
        }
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
        LOGI("AV info: %ux%u @ %.2f FPS, audio %.1f Hz",
             av.geometry.base_width, av.geometry.base_height,
             av.timing.fps, sampleRate);
    }
    init_audio(sampleRate);

    if (g_hw_render.context_reset) {
        g_hw_render.context_reset();
    }
    int desiredInterval = compute_desired_swap_interval(
        g_target_fps.load(std::memory_order_relaxed),
        g_display_hz.load(std::memory_order_relaxed)
    );
    EGLDisplay curDpy = eglGetCurrentDisplay();
    if (curDpy != EGL_NO_DISPLAY) {
        eglSwapInterval(curDpy, desiredInterval);
        g_active_swap_interval = desiredInterval;
    }
    g_swap_interval_dirty.store(false, std::memory_order_release);
    apply_target_fps_vars_locked();
    g_target_fps_dirty.store(false, std::memory_order_release);
    g_clock_ready = false;
    g_tick_accum_ns = 0;
    g_run_ms_ema = 10.0;
    g_rendered_frames.store(0, std::memory_order_relaxed);
    g_game_loaded = true;
    return JNI_TRUE;
}

RETRO_JNI(void, onSurfaceChanged)(JNIEnv*, jobject, jint w, jint h) {
    g_screen_w = w;
    g_screen_h = h;
    g_swap_interval_dirty.store(true, std::memory_order_release);
}

RETRO_JNI(void, onDrawFrame)(JNIEnv*, jobject) {
    if (!g_game_loaded.load(std::memory_order_relaxed) || !p_retro_run || g_paused.load(std::memory_order_relaxed)) {
        return;
    }

    int target = g_target_fps.load(std::memory_order_relaxed);
    float dispHz = g_display_hz.load(std::memory_order_relaxed);

    if (g_swap_interval_dirty.exchange(false, std::memory_order_acq_rel)) {
        int desired = compute_desired_swap_interval(target, dispHz);
        EGLDisplay curDpy = eglGetCurrentDisplay();
        if (curDpy != EGL_NO_DISPLAY && desired != g_active_swap_interval) {
            eglSwapInterval(curDpy, desired);
            g_active_swap_interval = desired;
            g_clock_ready = false;
            g_tick_accum_ns = 0;
        } else {
            g_active_swap_interval = desired;
        }
    }

    if (g_target_fps_dirty.exchange(false, std::memory_order_acq_rel)) {
        std::lock_guard<std::mutex> lock(g_mutex);
        apply_target_fps_vars_locked();
    }

    auto now = std::chrono::steady_clock::now();
    float effSwapHz = (g_active_swap_interval > 0) ? (dispHz / (float)g_active_swap_interval) : dispHz;

    int ticksToRun = 1;
    if (target == 30 && effSwapHz >= 26.0f && effSwapHz <= 35.0f) {
        // Exact 30Hz swap cadence: 2 PSP ticks per visual frame = 100% game speed, 33.3ms budget!
        ticksToRun = 2;
        g_clock_ready = false;
        g_tick_accum_ns = 0;
    } else if (effSwapHz >= 55.0f && effSwapHz <= 65.0f) {
        // Native 60Hz cadence: always 1 tick per vsync to avoid jitter-induced skipped frames
        ticksToRun = 1;
        g_clock_ready = false;
        g_tick_accum_ns = 0;
    } else {
        // 45Hz (on 90Hz panel) or unthrottled 90Hz/120Hz panel: exact steady-clock 59.94Hz tick accumulator
        if (!g_clock_ready) {
            g_last_tick_time = now;
            g_tick_accum_ns = PSP_EMU_TICK_NS;
            g_clock_ready = true;
        } else {
            int64_t dtNs = std::chrono::duration_cast<std::chrono::nanoseconds>(now - g_last_tick_time).count();
            g_last_tick_time = now;
            if (dtNs < 0) dtNs = 0;
            if (dtNs > PSP_EMU_TICK_NS * 3) dtNs = PSP_EMU_TICK_NS * 3;
            g_tick_accum_ns += dtNs;
        }
        ticksToRun = 0;
        while (g_tick_accum_ns >= PSP_EMU_TICK_NS && ticksToRun < 2) {
            g_tick_accum_ns -= PSP_EMU_TICK_NS;
            ticksToRun++;
        }
    }

    if (ticksToRun == 0) {
        present_cached_frame();
        return;
    }

    g_presented_this_call = false;
    auto batchStart = std::chrono::steady_clock::now();
    for (int i = 0; i < ticksToRun; ++i) {
        g_suppress_present = (i + 1 < ticksToRun);
        glBindFramebuffer(GL_FRAMEBUFFER, g_fbo);
        p_retro_run();
    }
    g_suppress_present = false;
    if (!g_presented_this_call) {
        present_cached_frame();
    }

    // Adaptive crowded-scene frameskip governor (with 1.5s cooldown so PPSSPP never thrashes)
    auto batchEnd = std::chrono::steady_clock::now();
    double runMs = std::chrono::duration<double, std::milli>(batchEnd - batchStart).count() / (double)ticksToRun;
    if (runMs > 0.5 && runMs < 150.0) {
        g_run_ms_ema = g_run_ms_ema * 0.85 + runMs * 0.15;
    }
    int64_t sinceGovMs = std::chrono::duration_cast<std::chrono::milliseconds>(batchEnd - g_last_gov_change).count();
    if (sinceGovMs >= 1500) {
        int nextFs = g_gov_frameskip;
        if (target == 0 && g_base_auto_fs.load(std::memory_order_relaxed)) {
            int floorFs = std::max(2, g_base_frameskip.load(std::memory_order_relaxed));
            if (g_run_ms_ema > 19.0 && g_gov_frameskip < 3) nextFs = 3;
            else if (g_run_ms_ema < 11.5 && g_gov_frameskip > floorFs) nextFs = floorFs;
        } else if (target == 30) {
            // Even in 30 FPS lock, escalate temporarily to 2 skips if a massive explosion spikes past 28ms/tick
            if (g_run_ms_ema > 28.0 && g_gov_frameskip < 2) nextFs = 2;
            else if (g_run_ms_ema < 18.0 && g_gov_frameskip > 1) nextFs = 1;
        }
        if (nextFs != g_gov_frameskip) {
            std::lock_guard<std::mutex> lock(g_mutex);
            g_gov_frameskip = nextFs;
            set_core_var_resolved_locked("ppsspp_frameskip", std::to_string(nextFs));
            g_last_gov_change = batchEnd;
            LOGI("Crowd governor adjusted frameskip=%d (ema=%.1fms, target=%d)", nextFs, g_run_ms_ema, target);
        }
    }
}

RETRO_JNI(void, setPaused)(JNIEnv*, jobject, jboolean paused) {
    g_paused.store(paused, std::memory_order_relaxed);
    if (!paused) {
        // Re-prime audio gently after resuming so there's no harsh burst
        g_audio_primed.store(false, std::memory_order_release);
        g_clock_ready = false;
        g_tick_accum_ns = 0;
    }
}

RETRO_JNI(void, resetGame)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_game_loaded.load() && p_retro_reset) {
        ring_reset();
        g_clock_ready = false;
        g_tick_accum_ns = 0;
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
    ring_reset();
    return p_retro_unserialize(buf.data(), (size_t)sz) ? JNI_TRUE : JNI_FALSE;
}

RETRO_JNI(void, setButton)(JNIEnv*, jobject, jint id, jboolean pressed) {
    if (id < 0 || id >= 32) return;
    uint32_t cur = g_buttons.load(std::memory_order_relaxed);
    while (!g_buttons.compare_exchange_weak(
        cur, pressed ? (cur | (1u << id)) : (cur & ~(1u << id)),
        std::memory_order_relaxed, std::memory_order_relaxed)) {}
}

RETRO_JNI(void, setAnalog)(JNIEnv*, jobject, jint x, jint y) {
    g_analog_x.store((int16_t)x, std::memory_order_relaxed);
    g_analog_y.store((int16_t)y, std::memory_order_relaxed);
}

RETRO_JNI(void, shutdown)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    shutdown_locked();
}

}
