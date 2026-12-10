// 罗根文件管家 —— 内置 libretro 模拟器前端（软件渲染）
// 负责：加载 libretro 内核 .so、驱动 retro_run、把画面用 GLES2 贴到 SurfaceView、
// 音频进环形缓冲交给 Kotlin 的 AudioTrack、触屏按键、即时存档（retro_serialize）。
#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <cstdarg>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <dlfcn.h>
#include <pthread.h>
#include <unistd.h>
#include <time.h>
#include <sys/stat.h>
#include <signal.h>
#include <unwind.h>
#include <fcntl.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <map>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "RGRetro"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// ---------------- libretro API 最小声明 ----------------
typedef bool (*retro_environment_t)(unsigned cmd, void *data);
typedef void (*retro_video_refresh_t)(const void *data, unsigned width, unsigned height, size_t pitch);
typedef void (*retro_audio_sample_t)(int16_t left, int16_t right);
typedef size_t (*retro_audio_sample_batch_t)(const int16_t *data, size_t frames);
typedef void (*retro_input_poll_t)(void);
typedef int16_t (*retro_input_state_t)(unsigned port, unsigned device, unsigned index, unsigned id);

struct retro_game_info {
    const char *path;
    const void *data;
    size_t size;
    const char *meta;
};

struct retro_game_geometry {
    unsigned base_width;
    unsigned base_height;
    unsigned max_width;
    unsigned max_height;
    float aspect_ratio;
};

struct retro_system_timing {
    double fps;
    double sample_rate;
};

struct retro_system_av_info {
    retro_game_geometry geometry;
    retro_system_timing timing;
};

struct retro_system_info {
    const char *library_name;
    const char *library_version;
    const char *valid_extensions;
    bool need_fullpath;
    bool block_extract;
};

struct retro_variable {
    const char *key;
    const char *value;
};

typedef void (*retro_log_printf_t)(int level, const char *fmt, ...);
struct retro_log_callback {
    retro_log_printf_t log;
};

enum {
    RETRO_ENVIRONMENT_SET_ROTATION = 1,
    RETRO_ENVIRONMENT_GET_OVERSCAN = 2,
    RETRO_ENVIRONMENT_GET_CAN_DUPE = 3,
    RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL = 8,
    RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY = 9,
    RETRO_ENVIRONMENT_SET_PIXEL_FORMAT = 10,
    RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS = 11,
    RETRO_ENVIRONMENT_SET_HW_RENDER = 14,
    RETRO_ENVIRONMENT_GET_VARIABLE = 15,
    RETRO_ENVIRONMENT_SET_VARIABLES = 16,
    RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE = 17,
    RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME = 18,
    RETRO_ENVIRONMENT_GET_LIBRETRO_PATH = 19,
    RETRO_ENVIRONMENT_GET_LOG_INTERFACE = 27,
    RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY = 31,
    RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO = 32,
    RETRO_ENVIRONMENT_SET_GEOMETRY = 37,
    RETRO_ENVIRONMENT_GET_INPUT_BITMASKS = 52,
    RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION = 53,
    RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE = 55,
    RETRO_ENVIRONMENT_GET_FASTFORWARDING = 49,
    RETRO_ENVIRONMENT_SET_CORE_OPTIONS = 56
};

enum { RETRO_PIXEL_FORMAT_0RGB1555 = 0, RETRO_PIXEL_FORMAT_XRGB8888 = 1, RETRO_PIXEL_FORMAT_RGB565 = 2 };

enum { RETRO_DEVICE_JOYPAD = 1, RETRO_DEVICE_ANALOG = 5 };
enum { RETRO_DEVICE_ID_JOYPAD_MASK = 256 };
enum {
    RETRO_DEVICE_ID_JOYPAD_B = 0, RETRO_DEVICE_ID_JOYPAD_Y = 1, RETRO_DEVICE_ID_JOYPAD_SELECT = 2,
    RETRO_DEVICE_ID_JOYPAD_START = 3, RETRO_DEVICE_ID_JOYPAD_UP = 4, RETRO_DEVICE_ID_JOYPAD_DOWN = 5,
    RETRO_DEVICE_ID_JOYPAD_LEFT = 6, RETRO_DEVICE_ID_JOYPAD_RIGHT = 7, RETRO_DEVICE_ID_JOYPAD_A = 8,
    RETRO_DEVICE_ID_JOYPAD_X = 9, RETRO_DEVICE_ID_JOYPAD_L = 10, RETRO_DEVICE_ID_JOYPAD_R = 11,
    RETRO_DEVICE_ID_JOYPAD_L2 = 12, RETRO_DEVICE_ID_JOYPAD_R2 = 13, RETRO_DEVICE_ID_JOYPAD_L3 = 14,
    RETRO_DEVICE_ID_JOYPAD_R3 = 15
};
enum { RETRO_MEMORY_SAVE_RAM = 0 };

// libretro 硬件渲染（GPU 内核用）
typedef void (*retro_hw_context_reset_t)(void);
typedef unsigned (*retro_hw_get_current_framebuffer_t)(void);
typedef void *(*retro_hw_get_proc_address_t)(const char *sym);

struct retro_hw_render_callback {
    unsigned context_type;
    retro_hw_context_reset_t context_reset;
    retro_hw_get_current_framebuffer_t get_current_framebuffer;
    retro_hw_get_proc_address_t get_proc_address;
    bool depth;
    bool stencil;
    bool bottom_left_origin;
    unsigned version_major;
    unsigned version_minor;
    bool cache_context;
    retro_hw_context_reset_t context_destroy;
    const char *extensions;
};

typedef void (*fn_void)(void);
typedef bool (*fn_load)(const struct retro_game_info *);
typedef void (*fn_unload)(void);
typedef void (*fn_setenv)(retro_environment_t);
typedef void (*fn_setcb_video)(retro_video_refresh_t);
typedef void (*fn_setcb_audio)(retro_audio_sample_t);
typedef void (*fn_setcb_batch)(retro_audio_sample_batch_t);
typedef void (*fn_setcb_poll)(retro_input_poll_t);
typedef void (*fn_setcb_state)(retro_input_state_t);
typedef void (*fn_getinfo)(struct retro_system_info *);
typedef void (*fn_getav)(struct retro_system_av_info *);
typedef void (*fn_setctl)(unsigned port, unsigned device);
typedef size_t (*fn_serialize_size)(void);
typedef bool (*fn_serialize)(void *, size_t);
typedef bool (*fn_unserialize)(const void *, size_t);
typedef void *(*fn_memory_data)(unsigned);
typedef size_t (*fn_memory_size)(unsigned);

struct Core {
    void *handle = nullptr;
    fn_void init = nullptr, deinit = nullptr, run = nullptr, reset = nullptr;
    fn_load load = nullptr;
    fn_unload unload = nullptr;
    fn_setenv setenv = nullptr;
    fn_setcb_video setvideo = nullptr;
    fn_setcb_audio setaudio = nullptr;
    fn_setcb_batch setbatch = nullptr;
    fn_setcb_poll setpoll = nullptr;
    fn_setcb_state setstate = nullptr;
    fn_getinfo getinfo = nullptr;
    fn_getav getav = nullptr;
    fn_setctl setctl = nullptr;
    fn_serialize_size ssize = nullptr;
    fn_serialize ser = nullptr;
    fn_unserialize unser = nullptr;
    fn_memory_data mdata = nullptr;
    fn_memory_size msize = nullptr;
};

// ---------------- 全局状态 ----------------
static Core g_core;
static bool g_inited = false;
static bool g_loaded = false;
static std::atomic<bool> g_running{false};
static std::atomic<bool> g_ff{false};
static std::atomic<bool> g_pause{false};
static pthread_t g_thread{};
static bool g_threadOn = false;

static std::string g_systemDir, g_saveDir, g_romPath, g_errm;
static std::map<std::string, std::string> g_vars;

static unsigned g_pixfmt = RETRO_PIXEL_FORMAT_0RGB1555;
// 很多内核（FCEUmm、Snes9x…）直接把 ROM 数据指针留着用，不能释放
static std::vector<uint8_t> g_romData;
static bool g_hwRender = false;

// 视频帧 CPU 副本
static std::vector<uint8_t> g_fb;
static unsigned g_fbW = 0, g_fbH = 0;
static size_t g_fbPitch = 0;
static int g_fbBpp = 2;
static int g_fbFmt = 0; // 0=1555 1=8888 2=565
static std::atomic<bool> g_fbNew{false};

static double g_fps = 60.0, g_sampleRate = 48000.0;
static unsigned g_baseW = 320, g_baseH = 240;

// 音频环形缓冲
static std::mutex g_amtx;
static std::condition_variable g_acv;
static const size_t AUD_CAP = 48000 * 2 * 4; // 4 秒立体声
static std::vector<int16_t> g_aring(AUD_CAP);
static size_t g_arhead = 0, g_arcount = 0;

// 输入
static std::atomic<int> g_pad[4][16];

// 窗口 / GL
static std::mutex g_wmtx;
static ANativeWindow *g_window = nullptr;
static ANativeWindow *g_glWindow = nullptr;
static std::vector<ANativeWindow *> g_retired;
static bool g_glReady = false;
static std::string g_logPath;   // 内核自己的输出（FBNeo 会说 romset 名、缺哪个文件）

static void coreLog(int level, const char *fmt, ...) {
    if (g_logPath.empty()) return;
    char buf[1024];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    FILE *f = fopen(g_logPath.c_str(), "a");
    if (!f) return;
    fprintf(f, "%s\n", buf);
    fclose(f);
}

static EGLDisplay g_dpy = EGL_NO_DISPLAY;
static EGLSurface g_surf = EGL_NO_SURFACE;
static EGLContext g_ctx = EGL_NO_CONTEXT;
static EGLConfig g_cfg = nullptr;
static GLuint g_tex = 0, g_prog = 0;
static GLint g_aPos = -1, g_aTex = -1, g_uTex = -1, g_uScan = -1, g_uSwap = -1;
static int g_texW = 0, g_texH = 0, g_texFmt = -1;
static std::atomic<bool> g_scan{false};
static std::atomic<long long> g_frames{0};
static std::atomic<long long> g_audioSamples{0};
static char g_phase[64] = "init";
static std::string g_corePath;

// 软件直写路径（不碰 EGL）：绝大多数内核都是软件渲染，走这条路最稳
static bool g_gpuCore = false;          // 该内核是否真的需要 GL
static ANativeWindow *g_softWindow = nullptr;
static int *g_xmap = nullptr;
static int g_xmapW = -1, g_xmapSrcW = -1;

static const char *VS =
        "attribute vec2 aPos;attribute vec2 aTex;varying vec2 vTex;"
        "void main(){gl_Position=vec4(aPos,0.0,1.0);vTex=aTex;}";
static const char *FS =
        "precision mediump float;varying vec2 vTex;uniform sampler2D uTex;uniform float uScan;uniform float uSwap;"
        "void main(){vec4 c=texture2D(uTex,vTex);if(uSwap>0.5){c=vec4(c.b,c.g,c.r,c.a);}"
        "float s=1.0;if(uScan>0.5){float f=mod(gl_FragCoord.y,2.0);s=(f<1.0)?1.0:0.72;}"
        "gl_FragColor=vec4(c.rgb*s,1.0);}";

static void applySurfaceLocked(ANativeWindow *w);

// ---------------- 环境回调 ----------------
static bool envCb(unsigned cmd, void *data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
        case RETRO_ENVIRONMENT_GET_LIBRETRO_PATH: {
            const char **out = (const char **) data;
            if (!out) return false;
            *out = cmd == RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY ? g_saveDir.c_str() : g_systemDir.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            unsigned fmt = *(unsigned *) data;
            g_pixfmt = fmt;
            g_fbFmt = fmt == RETRO_PIXEL_FORMAT_XRGB8888 ? 1 : (fmt == RETRO_PIXEL_FORMAT_RGB565 ? 2 : 0);
            g_fbBpp = g_fbFmt == 1 ? 4 : 2;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            *(bool *) data = true;
            return true;
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            return true;
        case RETRO_ENVIRONMENT_GET_OVERSCAN: {
            if (!data) return false;
            *(bool *) data = false;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
            return true;
        case RETRO_ENVIRONMENT_SET_ROTATION:
            return true;
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
            return true;
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            retro_hw_render_callback *cb = (retro_hw_render_callback *) data;
            if (!cb) return false;
            if (!g_gpuCore || !g_glReady) return false; // 软件内核就算来问也不给，避免它切成 GL 后黑屏
            if (cb->context_type != 2 && cb->context_type != 3) return false;
            cb->get_current_framebuffer = [](void) -> unsigned { return 0; };
            cb->get_proc_address = [](const char *n) -> void * { return (void *) eglGetProcAddress(n); };
            if (cb->version_major == 0) cb->version_major = cb->context_type == 3 ? 3 : 2;
            g_hwRender = true;
            LOGI("hw render accepted, es%d", (int) cb->version_major);
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            retro_variable *v = (retro_variable *) data;
            if (!v || !v->key) return false;
            auto it = g_vars.find(v->key);
            if (it == g_vars.end()) return false;
            v->value = it->second.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_SET_VARIABLES: {
            const retro_variable *v = (const retro_variable *) data;
            if (!v) return true;
            for (; v->key; ++v) {
                std::string def;
                if (v->value) {
                    std::string s(v->value);
                    // libretro v0 的默认值写法："描述; 值|选项1|选项2"
                    size_t sp = s.find(';');
                    if (sp != std::string::npos) {
                        s = s.substr(sp + 1);
                        while (!s.empty() && s[0] == ' ') s.erase(s.begin());
                        size_t bar = s.find('|');
                        def = bar == std::string::npos ? s : s.substr(0, bar);
                    } else {
                        def = s;
                    }
                }
                g_vars[v->key] = def;
            }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: {
            if (data) *(bool *) data = false;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: {
            retro_log_callback *cb = (retro_log_callback *) data;
            if (!cb) return false;
            cb->log = coreLog;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
        case RETRO_ENVIRONMENT_SET_GEOMETRY: {
            retro_system_av_info *av = (retro_system_av_info *) data;
            if (av) {
                g_baseW = av->geometry.base_width ? av->geometry.base_width : g_baseW;
                g_baseH = av->geometry.base_height ? av->geometry.base_height : g_baseH;
                if (av->timing.fps > 1.0) g_fps = av->timing.fps;
                if (av->timing.sample_rate > 8000.0) g_sampleRate = av->timing.sample_rate;
            }
            return true;
        }
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
            return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            return false;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
            return false;
        case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE: {
            if (!data) return false;
            *(int *) data = 3; // 视频 + 音频都开
            return true;
        }
        case RETRO_ENVIRONMENT_GET_FASTFORWARDING:
            if (!data) return false;
            *(bool *) data = g_ff.load();
            return true;
        default:
            return false;
    }
}

// ---------------- 视频回调 ----------------
static void videoCb(const void *data, unsigned w, unsigned h, size_t pitch) {
    if (!data || !w || !h) return;
    int bpp = g_fbFmt == 1 ? 4 : 2;
    size_t need = (size_t) w * (size_t) h * (size_t) bpp;
    if (g_fb.size() < need) g_fb.resize(need);
    if (bpp == 4) {
        for (unsigned y = 0; y < h; ++y) {
            memcpy(g_fb.data() + (size_t) y * w * 4, (const uint8_t *) data + pitch * y, (size_t) w * 4);
        }
    } else {
        for (unsigned y = 0; y < h; ++y) {
            memcpy(g_fb.data() + (size_t) y * w * 2, (const uint8_t *) data + pitch * y, (size_t) w * 2);
        }
    }
    g_fbW = w;
    g_fbH = h;
    g_fbPitch = (size_t) w * bpp;
    g_fbBpp = bpp;
    g_fbNew.store(true);
}

// ---------------- 音频回调 ----------------
static void audioPush(const int16_t *d, size_t frames) {
    g_audioSamples.fetch_add((long long) frames);
    std::lock_guard<std::mutex> lk(g_amtx);
    for (size_t i = 0; i < frames; ++i) {
        int16_t l = d[i * 2], r = d[i * 2 + 1];
        if (g_arcount >= AUD_CAP) { // 满了丢最老的，保证不出爆音
            g_arhead = (g_arhead + 1) % AUD_CAP;
            g_arcount--;
        }
        g_aring[(g_arhead + g_arcount) % AUD_CAP] = l;
        g_arcount++;
        if (g_arcount >= AUD_CAP) {
            g_arhead = (g_arhead + 1) % AUD_CAP;
            g_arcount--;
        }
        g_aring[(g_arhead + g_arcount) % AUD_CAP] = r;
        g_arcount++;
    }
    g_acv.notify_all();
}

static size_t audioBatch(const int16_t *data, size_t frames) {
    if (data && frames) audioPush(data, frames);
    return frames;
}

static void audioSample(int16_t l, int16_t r) {
    int16_t s[2] = {l, r};
    audioPush(s, 1);
}

static void inputPoll() {}

static int16_t inputState(unsigned port, unsigned device, unsigned index, unsigned id) {
    (void) index;
    if (port > 3) return 0;
    if (device == RETRO_DEVICE_JOYPAD) {
        if (id == RETRO_DEVICE_ID_JOYPAD_MASK) {
            int m = 0;
            for (int i = 0; i < 16; ++i) if (g_pad[port][i].load()) m |= (1 << i);
            return (int16_t) m;
        }
        if (id < 16) return (int16_t) (g_pad[port][id].load() ? 1 : 0);
    }
    if (device == RETRO_DEVICE_ANALOG) return 0;
    return 0;
}

// ---------------- GL ----------------
static GLuint makeShader(GLenum type, const char *src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetShaderInfoLog(s, sizeof(log), nullptr, log);
        LOGE("shader fail: %s", log);
        glDeleteShader(s);
        return 0;
    }
    return s;
}

static bool glInit(ANativeWindow *win) {
    g_dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (g_dpy == EGL_NO_DISPLAY) { LOGE("no egl display"); return false; }
    if (!eglInitialize(g_dpy, nullptr, nullptr)) { LOGE("egl init fail"); return false; }
    EGLint attrs[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 0,
            EGL_DEPTH_SIZE, 0, EGL_STENCIL_SIZE, 0,
            EGL_NONE};
    EGLint n = 0;
    if (!eglChooseConfig(g_dpy, attrs, &g_cfg, 1, &n) || n < 1) { LOGE("no egl config"); return false; }
    g_surf = eglCreateWindowSurface(g_dpy, g_cfg, win, nullptr);
    if (g_surf == EGL_NO_SURFACE) { LOGE("no egl surface"); return false; }
    EGLint ctxAttrs[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    g_ctx = eglCreateContext(g_dpy, g_cfg, EGL_NO_CONTEXT, ctxAttrs);
    if (g_ctx == EGL_NO_CONTEXT) { LOGE("no egl ctx"); return false; }
    if (!eglMakeCurrent(g_dpy, g_surf, g_surf, g_ctx)) { LOGE("make current fail"); return false; }

    GLuint vs = makeShader(GL_VERTEX_SHADER, VS), fs = makeShader(GL_FRAGMENT_SHADER, FS);
    if (!vs || !fs) return false;
    g_prog = glCreateProgram();
    glAttachShader(g_prog, vs);
    glAttachShader(g_prog, fs);
    glLinkProgram(g_prog);
    GLint ok = 0;
    glGetProgramiv(g_prog, GL_LINK_STATUS, &ok);
    if (!ok) { LOGE("link fail"); return false; }
    g_aPos = glGetAttribLocation(g_prog, "aPos");
    g_aTex = glGetAttribLocation(g_prog, "aTex");
    g_uTex = glGetUniformLocation(g_prog, "uTex");
    g_uScan = glGetUniformLocation(g_prog, "uScan");
    g_uSwap = glGetUniformLocation(g_prog, "uSwap");
    glGenTextures(1, &g_tex);
    glBindTexture(GL_TEXTURE_2D, g_tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_BLEND);
    g_texW = g_texH = 0;
    g_texFmt = -1;
    g_glReady = true;
    // 建好后立刻解绑：同一个 EGL 上下文同一时刻只能在一个线程上 current，
    // 不解绑的话 UI 线程会一直占着，运行线程每帧的 eglMakeCurrent 会失败，GL 调用就成了“无上下文”
    eglMakeCurrent(g_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    return true;
}

static void glDestroy() {
    if (g_dpy != EGL_NO_DISPLAY) {
        eglMakeCurrent(g_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_surf != EGL_NO_SURFACE) eglDestroySurface(g_dpy, g_surf);
        if (g_ctx != EGL_NO_CONTEXT) eglDestroyContext(g_dpy, g_ctx);
        eglTerminate(g_dpy);
    }
    g_dpy = EGL_NO_DISPLAY;
    g_surf = EGL_NO_SURFACE;
    g_ctx = EGL_NO_CONTEXT;
    g_tex = 0;
    g_prog = 0;
    g_glReady = false;
    g_texW = g_texH = 0;
    g_texFmt = -1;
}

static void drawFrame() {
    if (!g_glReady || !g_fbNew.exchange(false)) return;
    if (!g_fbW || !g_fbH) return;
    if (g_texW != (int) g_fbW || g_texH != (int) g_fbH || g_texFmt != g_fbFmt) {
        glBindTexture(GL_TEXTURE_2D, g_tex);
        GLint fmt = g_fbFmt == 1 ? GL_RGBA : (g_fbFmt == 2 ? GL_RGB : GL_RGBA);
        GLenum type = g_fbFmt == 1 ? GL_UNSIGNED_BYTE : (g_fbFmt == 2 ? GL_UNSIGNED_SHORT_5_6_5 : GL_UNSIGNED_SHORT_5_5_5_1);
        glTexImage2D(GL_TEXTURE_2D, 0, fmt, g_fbW, g_fbH, 0, fmt, type, g_fb.data());
        g_texW = g_fbW;
        g_texH = g_fbH;
        g_texFmt = g_fbFmt;
    } else {
        glBindTexture(GL_TEXTURE_2D, g_tex);
        GLint fmt = g_fbFmt == 1 ? GL_RGBA : (g_fbFmt == 2 ? GL_RGB : GL_RGBA);
        GLenum type = g_fbFmt == 1 ? GL_UNSIGNED_BYTE : (g_fbFmt == 2 ? GL_UNSIGNED_SHORT_5_6_5 : GL_UNSIGNED_SHORT_5_5_5_1);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, g_fbW, g_fbH, fmt, type, g_fb.data());
    }

    EGLint sw = 0, sh = 0;
    eglQuerySurface(g_dpy, g_surf, EGL_WIDTH, &sw);
    eglQuerySurface(g_dpy, g_surf, EGL_HEIGHT, &sh);
    if (sw <= 0 || sh <= 0) return;
    glViewport(0, 0, sw, sh);
    glClearColor(0.f, 0.f, 0.f, 1.f);
    glClear(GL_COLOR_BUFFER_BIT);

    // 等比铺满，留黑边
    float srcAsp = (float) g_fbW / (float) g_fbH;
    float dstAsp = (float) sw / (float) sh;
    int vx = 0, vy = 0, vw = sw, vh = sh;
    if (srcAsp > dstAsp) {
        vh = (int) (sw / srcAsp);
        vy = (sh - vh) / 2;
    } else {
        vw = (int) (sh * srcAsp);
        vx = (sw - vw) / 2;
    }
    glViewport(vx, vy, vw, vh);

    glUseProgram(g_prog);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, g_tex);
    glUniform1i(g_uTex, 0);
    glUniform1f(g_uScan, g_scan.load() ? 1.f : 0.f);
    glUniform1f(g_uSwap, g_fbFmt == 1 ? 1.f : 0.f);

    float quad[] = {-1.f, -1.f, 0.f, 1.f, 1.f, -1.f, 1.f, 1.f, -1.f, 1.f, 0.f, 0.f, 1.f, 1.f, 1.f, 0.f};
    glEnableVertexAttribArray(g_aPos);
    glEnableVertexAttribArray(g_aTex);
    glVertexAttribPointer(g_aPos, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), quad);
    glVertexAttribPointer(g_aTex, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), quad + 2);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    eglSwapBuffers(g_dpy, g_surf);
}

// ---------------- 软件直写（ANativeWindow lock，无需 EGL） ----------------
static inline size_t strideBytes(const ANativeWindow_Buffer &b, bool b32) {
    return (size_t) b.stride * (b32 ? 4 : 2);
}

static void blitFrame() {
    snprintf(g_phase, sizeof(g_phase), "blit");
    ANativeWindow *w = g_softWindow;
    if (!w || !g_fbW || !g_fbH || g_fb.empty()) { g_fbNew.store(false); return; }
    ANativeWindow_Buffer buf;
    if (ANativeWindow_lock(w, &buf, nullptr) != 0) return;
    g_fbNew.store(false);
    int dw = buf.width, dh = buf.height;
    if (dw <= 0 || dh <= 0 || !buf.bits) { ANativeWindow_unlockAndPost(w); return; }
    bool b32 = buf.format != 4; // 4=RGB_565，其余按 32 位处理
    size_t sb = strideBytes(buf, b32);
    uint8_t *base = (uint8_t *) buf.bits;

    float srcAsp = (float) g_fbW / (float) g_fbH;
    float dstAsp = (float) dw / (float) dh;
    int vw, vh;
    if (srcAsp > dstAsp) { vw = dw; vh = (int) ((float) dw / srcAsp); }
    else { vh = dh; vw = (int) ((float) dh * srcAsp); }
    if (vw < 1) vw = 1;
    if (vh < 1) vh = 1;
    if (vw > dw) vw = dw;
    if (vh > dh) vh = dh;
    int ox = (dw - vw) / 2, oy = (dh - vh) / 2;

    if (g_xmapW != vw || g_xmapSrcW != (int) g_fbW) {
        free(g_xmap);
        g_xmap = (int *) malloc(sizeof(int) * (size_t) vw);
        for (int x = 0; x < vw; ++x) g_xmap[x] = (int) ((long long) x * g_fbW / vw);
        g_xmapW = vw;
        g_xmapSrcW = (int) g_fbW;
    }

    // 整屏先涂黑（黑边与画面区域都会被覆盖）
    for (int y = 0; y < dh; ++y) {
        uint8_t *row = base + (size_t) y * sb;
        if (b32) {
            uint32_t *p32 = (uint32_t *) row;
            for (int x = 0; x < dw; ++x) p32[x] = 0xFF000000u;
        } else {
            memset(row, 0, sb);
        }
    }

    bool scan = g_scan.load();
    int fmt = g_fbFmt;
    for (int y = 0; y < vh; ++y) {
        int sy = (int) ((long long) y * g_fbH / vh);
        const uint8_t *srow = g_fb.data() + (size_t) sy * g_fbPitch;
        int dy = oy + y;
        bool dim = scan && (y & 1);
        if (b32) {
            uint32_t *d = (uint32_t *) (base + (size_t) dy * sb) + ox;
            if (fmt == 1) {
                const uint32_t *s32 = (const uint32_t *) srow;
                for (int x = 0; x < vw; ++x) {
                    uint32_t p = 0xFF000000u | (s32[g_xmap[x]] & 0x00FFFFFFu);
                    d[x] = dim ? ((p & 0xFF000000u) | ((p >> 1) & 0x7F7F7Fu)) : p;
                }
            } else if (fmt == 2) {
                const uint16_t *s16 = (const uint16_t *) srow;
                for (int x = 0; x < vw; ++x) {
                    uint16_t v = s16[g_xmap[x]];
                    uint32_t p = 0xFF000000u | ((uint32_t) ((v >> 11) & 0x1F) << 19) |
                                 ((uint32_t) ((v >> 5) & 0x3F) << 10) | ((uint32_t) (v & 0x1F) << 3);
                    d[x] = dim ? ((p & 0xFF000000u) | ((p >> 1) & 0x7F7F7Fu)) : p;
                }
            } else {
                const uint16_t *s16 = (const uint16_t *) srow;
                for (int x = 0; x < vw; ++x) {
                    uint16_t v = s16[g_xmap[x]];
                    uint32_t p = 0xFF000000u | ((uint32_t) ((v >> 10) & 0x1F) << 19) |
                                 ((uint32_t) ((v >> 5) & 0x1F) << 11) | ((uint32_t) (v & 0x1F) << 3);
                    d[x] = dim ? ((p & 0xFF000000u) | ((p >> 1) & 0x7F7F7Fu)) : p;
                }
            }
        } else {
            uint16_t *d = (uint16_t *) (base + (size_t) dy * sb) + ox;
            for (int x = 0; x < vw; ++x) {
                uint16_t v = ((const uint16_t *) srow)[g_xmap[x]];
                uint16_t p;
                if (fmt == 1) {
                    uint32_t c = ((const uint32_t *) srow)[g_xmap[x]];
                    p = (uint16_t) ((((c >> 19) & 0x1F) << 11) | (((c >> 10) & 0x3F) << 5) | ((c >> 3) & 0x1F));
                } else {
                    p = v; // 565 直接搬
                }
                d[x] = (dim && p) ? (uint16_t) (p >> 1) : p;
            }
        }
    }
    ANativeWindow_unlockAndPost(w);
    g_frames.fetch_add(1);
}

// ---------------- 运行线程 ----------------
static double nowSec() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double) ts.tv_sec + (double) ts.tv_nsec / 1e9;
}

static void *runLoop(void *) {
    double frameDur = 1.0 / (g_fps > 1.0 ? g_fps : 60.0);
    double next = nowSec();
    while (g_running.load()) {
        snprintf(g_phase, sizeof(g_phase), "run");
        if (!g_pause.load() && g_core.run) {
            // 快进：一帧的时间片里多跑几步（4 倍），不是只把等待去掉
            int steps = g_ff.load() ? 4 : 1;
            for (int i = 0; i < steps; ++i) g_core.run();
        }
        {
            std::lock_guard<std::mutex> lk(g_wmtx);
            if (!g_hwRender) {
                if (g_softWindow && g_softWindow == g_window) blitFrame();
            } else if (g_glReady && g_glWindow == g_window) {
                eglMakeCurrent(g_dpy, g_surf, g_surf, g_ctx);
                eglSwapBuffers(g_dpy, g_surf);
                g_frames.fetch_add(1);
            }
            for (auto w : g_retired) ANativeWindow_release(w);
            g_retired.clear();
        }

        if (g_ff.load()) continue;
        next += frameDur;
        double t = nowSec();
        if (next > t) {
            double d = next - t;
            if (d > 0.002) usleep((useconds_t) ((d - 0.001) * 1e6));
        } else if (t - next > 0.25) {
            next = t;
        }
    }
    return nullptr;
}

// ---------------- 存档 ----------------
static bool writeFile(const std::string &p, const void *d, size_t n) {
    FILE *f = fopen(p.c_str(), "wb");
    if (!f) return false;
    bool ok = fwrite(d, 1, n, f) == n;
    fclose(f);
    return ok;
}

static bool readFile(const std::string &p, void *d, size_t n) {
    FILE *f = fopen(p.c_str(), "rb");
    if (!f) return false;
    bool ok = fread(d, 1, n, f) == n;
    fclose(f);
    return ok;
}

static std::string sramPath() {
    std::string base = g_romPath;
    size_t sl = base.find_last_of('/');
    std::string name = sl == std::string::npos ? base : base.substr(sl + 1);
    return g_saveDir + "/" + name + ".srm";
}

static void saveSram() {
    if (!g_core.mdata || !g_core.msize) return;
    void *d = g_core.mdata(RETRO_MEMORY_SAVE_RAM);
    size_t n = g_core.msize(RETRO_MEMORY_SAVE_RAM);
    if (!d || !n) return;
    writeFile(sramPath(), d, n);
    LOGI("sram saved %zu", n);
}

static void loadSram() {
    if (!g_core.mdata || !g_core.msize) return;
    void *d = g_core.mdata(RETRO_MEMORY_SAVE_RAM);
    size_t n = g_core.msize(RETRO_MEMORY_SAVE_RAM);
    if (!d || !n) return;
    if (readFile(sramPath(), d, n)) LOGI("sram loaded %zu", n);
}

// ---------------- 崩溃捕获（内核 SIGSEGV 也留个现场） ----------------
static char g_crashPath[512] = {0};

struct BtState {
    int fd;
    int count;
};

static _Unwind_Reason_Code btCb(struct _Unwind_Context *ctx, void *arg) {
    BtState *st = (BtState *) arg;
    uintptr_t ip = _Unwind_GetIP(ctx);
    if (ip) {
        char buf[40];
        int n = snprintf(buf, sizeof(buf), "%016lx ", (unsigned long) ip);
        if (n > 0) write(st->fd, buf, (size_t) n);
        st->count++;
    }
    return st->count > 24 ? _URC_END_OF_STACK : _URC_NO_REASON;
}

static void crashHandler(int sig, siginfo_t *info, void *) {
    int fd = open(g_crashPath[0] ? g_crashPath : "/dev/null", O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd >= 0) {
        char h[160];
        int n = snprintf(h, sizeof(h), "phase=%s core=%s\nsignal=%d (%s) addr=%p\nbt: ", g_phase, g_corePath.empty() ? "?" : g_corePath.c_str(), sig,
                         sig == SIGSEGV ? "SEGV" : sig == SIGBUS ? "BUS" : sig == SIGABRT ? "ABRT" : sig == SIGILL ? "ILL" : "?",
                         info ? info->si_addr : nullptr);
        if (n > 0) write(fd, h, (size_t) n);
        BtState st{fd, 0};
        _Unwind_Backtrace(btCb, &st);
        write(fd, "\n", 1);
        close(fd);
    }
    _exit(1);
}

static void installCrashHandler() {
    static bool done = false;
    if (done) return;
    done = true;
    static char altStack[SIGSTKSZ * 4];
    stack_t ss{};
    ss.ss_sp = altStack;
    ss.ss_size = sizeof(altStack);
    sigaltstack(&ss, nullptr);
    struct sigaction sa{};
    sa.sa_sigaction = crashHandler;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGSEGV, &sa, nullptr);
    sigaction(SIGBUS, &sa, nullptr);
    sigaction(SIGABRT, &sa, nullptr);
    sigaction(SIGILL, &sa, nullptr);
    sigaction(SIGFPE, &sa, nullptr);
}

// 序列化期间暂停运行线程；无论从哪个 return 出去都要恢复，否则游戏会永久卡住
struct PauseGuard {
    PauseGuard() {
        g_pause.store(true);
        usleep(40000);
    }
    ~PauseGuard() { g_pause.store(false); }
};

// ---------------- JNI ----------------
extern "C" JNIEXPORT jboolean JNICALL
Java_com_luogen_filehub_data_RetroPlayer_loadCore(JNIEnv *env, jobject, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    // 上一个内核还留着句柄（上一局 load_game 失败、或异常退出没走到 stop）：
    // 必须先关掉，否则这里会复用旧 handle，dlsym 出来还是旧内核的函数
    if (g_core.handle) {
        if (g_loaded && g_core.unload) g_core.unload();
        g_loaded = false;
        if (g_inited && g_core.deinit) g_core.deinit();
        g_inited = false;
        dlclose(g_core.handle);
        g_core = Core();
    }
    g_corePath = p ? p : "";
    if (!g_core.handle) {
        g_core.handle = dlopen(p, RTLD_NOW | RTLD_LOCAL);
    }
    env->ReleaseStringUTFChars(path, p);
    if (!g_core.handle) { g_errm = std::string("dlopen: ") + dlerror(); return JNI_FALSE; }
    void *h = g_core.handle;
    g_core.init = (fn_void) dlsym(h, "retro_init");
    g_core.deinit = (fn_void) dlsym(h, "retro_deinit");
    g_core.run = (fn_void) dlsym(h, "retro_run");
    g_core.reset = (fn_void) dlsym(h, "retro_reset");
    g_core.load = (fn_load) dlsym(h, "retro_load_game");
    g_core.unload = (fn_void) dlsym(h, "retro_unload_game");
    g_core.setenv = (fn_setenv) dlsym(h, "retro_set_environment");
    g_core.setvideo = (fn_setcb_video) dlsym(h, "retro_set_video_refresh");
    g_core.setaudio = (fn_setcb_audio) dlsym(h, "retro_set_audio_sample");
    g_core.setbatch = (fn_setcb_batch) dlsym(h, "retro_set_audio_sample_batch");
    g_core.setpoll = (fn_setcb_poll) dlsym(h, "retro_set_input_poll");
    g_core.setstate = (fn_setcb_state) dlsym(h, "retro_set_input_state");
    g_core.getinfo = (fn_getinfo) dlsym(h, "retro_get_system_info");
    g_core.getav = (fn_getav) dlsym(h, "retro_get_system_av_info");
    g_core.setctl = (fn_setctl) dlsym(h, "retro_set_controller_port_device");
    g_core.ssize = (fn_serialize_size) dlsym(h, "retro_serialize_size");
    g_core.ser = (fn_serialize) dlsym(h, "retro_serialize");
    g_core.unser = (fn_unserialize) dlsym(h, "retro_unserialize");
    g_core.mdata = (fn_memory_data) dlsym(h, "retro_get_memory_data");
    g_core.msize = (fn_memory_size) dlsym(h, "retro_get_memory_size");
    if (!g_core.init || !g_core.run || !g_core.load || !g_core.setenv) {
        g_errm = "内核缺少 libretro 导出符号";
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_luogen_filehub_data_RetroPlayer_setup(JNIEnv *env, jobject, jstring rom, jstring sysDir, jstring saveDir) {
    if (!g_core.handle) { g_errm = "内核未加载"; return JNI_FALSE; }
    const char *r = env->GetStringUTFChars(rom, nullptr);
    const char *s = env->GetStringUTFChars(sysDir, nullptr);
    const char *d = env->GetStringUTFChars(saveDir, nullptr);
    g_romPath = r;
    g_systemDir = s;
    g_saveDir = d;
    env->ReleaseStringUTFChars(rom, r);
    env->ReleaseStringUTFChars(sysDir, s);
    env->ReleaseStringUTFChars(saveDir, d);

    g_core.setenv(envCb);
    g_core.setvideo(videoCb);
    g_core.setaudio(audioSample);
    g_core.setbatch(audioBatch);
    g_core.setpoll(inputPoll);
    g_core.setstate(inputState);

    if (!g_inited) {
        g_core.init();
        g_inited = true;
    }
    struct retro_system_info si{};
    if (g_core.getinfo) {
        g_core.getinfo(&si);
        LOGI("core %s %s", si.library_name ? si.library_name : "?", si.library_version ? si.library_version : "?");
    }

    struct retro_game_info gi{};
    gi.path = g_romPath.c_str();
    gi.data = nullptr;
    gi.size = 0;
    gi.meta = nullptr;

    // 内核不要求完整路径时，按 libretro 规范把文件读进内存一起给它（很多老内核只认 data）
    g_romData.clear();
    bool needPathOnly = true;
    if (g_core.getinfo && !si.need_fullpath) needPathOnly = false;
    if (!needPathOnly) {
        FILE *rf = fopen(g_romPath.c_str(), "rb");
        if (!rf) { g_errm = "读不出 ROM 文件（没有存储权限？）"; return JNI_FALSE; }
        long sz = ftell(rf);
        fseek(rf, 0, SEEK_END);
        sz = ftell(rf);
        fseek(rf, 0, SEEK_SET);
        if (sz > 0 && sz < (512L * 1024 * 1024)) {
            g_romData.resize((size_t) sz);
            size_t rd = fread(g_romData.data(), 1, (size_t) sz, rf);
            if (rd == (size_t) sz) {
                gi.data = g_romData.data();
                gi.size = (size_t) sz;
            }
        }
        fclose(rf);
    }

    if (g_gpuCore) {
        std::lock_guard<std::mutex> lk(g_wmtx);
        if (g_window) {
            ANativeWindow_acquire(g_window);
            applySurfaceLocked(g_window);
        }
        if (!g_glReady) {
            g_errm = "这个内核必须用 GPU（OpenGL ES），但这台机器没建起 GL 上下文，所以进不去";
            return JNI_FALSE;
        }
    }
    bool bound = false;
    if (g_glReady && g_dpy != EGL_NO_DISPLAY) bound = eglMakeCurrent(g_dpy, g_surf, g_surf, g_ctx);
    snprintf(g_phase, sizeof(g_phase), "load");
    bool loadedOk = g_core.load(&gi);
    if (bound) eglMakeCurrent(g_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    snprintf(g_phase, sizeof(g_phase), "loaded");
    if (!loadedOk) { g_errm = "内核拒绝加载这个文件（格式不支持 / 文件损坏 / 缺少 BIOS）"; return JNI_FALSE; }
    // 注意：不释放 g_romData —— 内核运行期间会一直引用这块内存
    g_loaded = true;
    if (g_core.setctl) g_core.setctl(0, RETRO_DEVICE_JOYPAD);

    struct retro_system_av_info av{};
    if (g_core.getav) g_core.getav(&av);
    if (av.timing.fps > 1.0) g_fps = av.timing.fps;
    if (av.timing.sample_rate > 8000.0) g_sampleRate = av.timing.sample_rate;
    g_baseW = av.geometry.base_width ? av.geometry.base_width : 320;
    g_baseH = av.geometry.base_height ? av.geometry.base_height : 240;
    loadSram();
    LOGI("loaded rom, %ux%u fps=%.2f sr=%.0f", g_baseW, g_baseH, g_fps, g_sampleRate);
    return JNI_TRUE;
}

// 调用前需持有 g_wmtx；w 是本函数接管的一个引用（可能为 null）
static void applySurfaceLocked(ANativeWindow *w) {
    if (g_glReady) glDestroy();
    g_glWindow = nullptr;
    g_softWindow = nullptr; // 只清引用
    if (g_window && g_window != w) {
        g_retired.push_back(g_window); // 交给运行线程在下一帧之后释放
        g_window = nullptr;
    }
    if (!w) return;
    g_window = w;
    if (g_gpuCore && glInit(w)) {
        g_glWindow = w;
        LOGI("gl ready (gpu core)");
        return;
    }
    if (g_gpuCore) LOGE("gl init failed, fallback to soft blit");
    g_softWindow = w;
    // 宽高一并传 0：让缓冲尺寸跟随 Surface 当前尺寸（转屏后不会保持旧尺寸被拉伸）
    ANativeWindow_setBuffersGeometry(w, 0, 0, WINDOW_FORMAT_RGBX_8888);
    LOGI("soft surface %dx%d", ANativeWindow_getWidth(w), ANativeWindow_getHeight(w));
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_setCoreLogPath(JNIEnv *env, jobject, jstring path) {
    if (!path) { g_logPath.clear(); return; }
    const char *p = env->GetStringUTFChars(path, nullptr);
    if (p) { g_logPath = p; env->ReleaseStringUTFChars(path, p); }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_luogen_filehub_data_RetroPlayer_glReady(JNIEnv *, jobject) {
    return (g_gpuCore && g_glReady) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_setSurface(JNIEnv *env, jobject, jobject surface) {
    ANativeWindow *w = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    std::lock_guard<std::mutex> lk(g_wmtx);
    bool okMode = g_gpuCore ? g_glReady : (g_softWindow != nullptr);
    if (w && w == g_window && okMode) {
        if (!g_gpuCore) {
            ANativeWindow_setBuffersGeometry(w, 0, 0, WINDOW_FORMAT_RGBX_8888);
            g_xmapW = g_xmapSrcW = -1; // 尺寸可能变了，重算映射
        }
        ANativeWindow_release(w);
        return;
    }
    applySurfaceLocked(w);
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_start(JNIEnv *, jobject) {
    if (!g_loaded || g_running.load()) return;
    g_running.store(true);
    if (!g_threadOn) {
        pthread_attr_t attr;
        pthread_attr_init(&attr);
        pthread_attr_setstacksize(&attr, 16 * 1024 * 1024); // 老内核递归深，栈给足
        pthread_create(&g_thread, &attr, runLoop, nullptr);
        pthread_attr_destroy(&attr);
        g_threadOn = true;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_stop(JNIEnv *, jobject) {
    g_running.store(false);
    if (g_threadOn) {
        pthread_join(g_thread, nullptr);
        g_threadOn = false;
    }
    saveSram();
    {
        std::lock_guard<std::mutex> lk(g_wmtx);
        if (g_glReady) glDestroy();
        if (g_window) { ANativeWindow_release(g_window); g_window = nullptr; }
        g_softWindow = nullptr;
        g_glWindow = nullptr;
        free(g_xmap);
        g_xmap = nullptr;
        g_xmapW = g_xmapSrcW = -1;
        for (auto w : g_retired) ANativeWindow_release(w);
        g_retired.clear();
    }
    // 卸载内核，下一个 ROM 才能换另一个内核
    if (g_loaded && g_core.unload) g_core.unload();
    g_loaded = false;
    if (g_inited && g_core.deinit) g_core.deinit();
    g_inited = false;
    if (g_core.handle) { dlclose(g_core.handle); g_core = Core(); }
    g_romData.clear();
    g_romData.shrink_to_fit();
    g_hwRender = false;
    g_vars.clear();
    g_fbNew.store(false);
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_setButton(JNIEnv *, jobject, jint id, jboolean down) {
    if (id < 0 || id > 15) return;
    for (int p = 0; p < 4; ++p) g_pad[p][id].store(down);
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_setFastForward(JNIEnv *, jobject, jboolean on) {
    g_ff.store(on);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_luogen_filehub_data_RetroPlayer_readAudio(JNIEnv *env, jobject, jshortArray arr) {
    jsize len = env->GetArrayLength(arr);
    if (len <= 0) return 0;
    int16_t tmp[4096];
    jsize want = len > (jsize) 4096 ? 4096 : len;
    size_t got = 0;
    {
        std::unique_lock<std::mutex> lk(g_amtx);
        if (g_arcount == 0) g_acv.wait_for(lk, std::chrono::milliseconds(6));
        while (got < (size_t) want && g_arcount > 0) {
            tmp[got++] = g_aring[g_arhead];
            g_arhead = (g_arhead + 1) % AUD_CAP;
            g_arcount--;
        }
    }
    if (got) env->SetShortArrayRegion(arr, 0, (jsize) got, tmp);
    return (jint) got;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_luogen_filehub_data_RetroPlayer_sampleRate(JNIEnv *, jobject) { return (jint) g_sampleRate; }

extern "C" JNIEXPORT jfloat JNICALL
Java_com_luogen_filehub_data_RetroPlayer_fps(JNIEnv *, jobject) { return (jfloat) g_fps; }

extern "C" JNIEXPORT jint JNICALL
Java_com_luogen_filehub_data_RetroPlayer_stateSize(JNIEnv *, jobject) {
    if (!g_core.ssize) return 0;
    return (jint) g_core.ssize();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_luogen_filehub_data_RetroPlayer_saveState(JNIEnv *env, jobject, jstring path) {
    if (!g_loaded) { g_errm = "游戏还没加载，先等画面出来"; return JNI_FALSE; }
    if (!g_core.ssize || !g_core.ser) { g_errm = "这个内核不支持即时存档"; return JNI_FALSE; }
    // 先让运行线程停一帧，避免内核在序列化时被 retro_run 并发改内存（PauseGuard 保证一定恢复）
    PauseGuard pause;
    size_t n = g_core.ssize();
    if (!n) { g_errm = "这个内核不支持即时存档"; return JNI_FALSE; }
    std::vector<uint8_t> buf(n);
    if (!g_core.ser(buf.data(), n)) { g_errm = "存档失败"; return JNI_FALSE; }
    const char *p = env->GetStringUTFChars(path, nullptr);
    bool ok = p && writeFile(p, buf.data(), n);
    if (p) env->ReleaseStringUTFChars(path, p);
    if (!ok) g_errm = "写不进存档文件";
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_luogen_filehub_data_RetroPlayer_loadState(JNIEnv *env, jobject, jstring path) {
    if (!g_loaded) { g_errm = "游戏还没加载，先等画面出来"; return JNI_FALSE; }
    if (!g_core.ssize || !g_core.unser) { g_errm = "这个内核不支持即时存档"; return JNI_FALSE; }
    PauseGuard pause;
    size_t n = g_core.ssize();
    if (!n) { g_errm = "这个内核不支持即时存档"; return JNI_FALSE; }
    std::vector<uint8_t> buf(n);
    const char *p = env->GetStringUTFChars(path, nullptr);
    bool ok = p && readFile(p, buf.data(), n);
    if (p) env->ReleaseStringUTFChars(path, p);
    if (!ok) { g_errm = "存档文件不存在"; return JNI_FALSE; }
    bool r = g_core.unser(buf.data(), n);
    if (!r) g_errm = "读档被内核拒绝（存档不匹配）";
    return r ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_reset(JNIEnv *, jobject) {
    if (g_core.reset) g_core.reset();
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_setScanlines(JNIEnv *, jobject, jboolean on) {
    g_scan.store(on);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_luogen_filehub_data_RetroPlayer_lastError(JNIEnv *env, jobject) {
    return env->NewStringUTF(g_errm.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_setCrashPath(JNIEnv *env, jobject, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    snprintf(g_crashPath, sizeof(g_crashPath), "%s", p ? p : "");
    env->ReleaseStringUTFChars(path, p);
    installCrashHandler();
}

extern "C" JNIEXPORT void JNICALL
Java_com_luogen_filehub_data_RetroPlayer_setGpuCore(JNIEnv *, jobject, jboolean gpu) {
    bool want = gpu;
    if (want == g_gpuCore) return;
    g_gpuCore = want;
    std::lock_guard<std::mutex> lk(g_wmtx);
    if (g_window) {
        ANativeWindow_acquire(g_window);
        applySurfaceLocked(g_window); // 用现有 Surface 重建对应模式的呈现器
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_luogen_filehub_data_RetroPlayer_diag(JNIEnv *env, jobject) {
    char b[256];
    snprintf(b, sizeof(b), "frames=%lld audio=%lld %ux%u fps=%.1f fmt=%d hw=%d core=%s",
             (long long) g_frames.load(), (long long) g_audioSamples.load(),
             g_fbW, g_fbH, g_fps, g_fbFmt, g_hwRender ? 1 : 0,
             g_corePath.empty() ? "?" : g_corePath.substr(g_corePath.find_last_of('/') + 1).c_str());
    return env->NewStringUTF(b);
}
