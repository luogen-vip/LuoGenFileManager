#include "unrar_core.hpp"

#include <clocale>
#include <cstring>
#include <cstdio>
#include "dll.hpp"
#include <cwchar>

namespace {

// unrar 内部把文件名从宽字符转本地编码，C locale 下中文会转成空串导致建文件失败。
// 进程里把 ctype 设成 UTF-8，中文名才能正常落到磁盘。
void ensureUtf8Locale() {
    static bool done = []() {
        if (setlocale(LC_ALL, "C.UTF-8") != nullptr) return true;
        if (setlocale(LC_ALL, "en_US.UTF-8") != nullptr) return true;
        setlocale(LC_ALL, "");
        return true;
    }();
    (void) done;
}

// UTF-8 -> wchar_t（不依赖 unrar 的 CharToWide，避免头文件依赖）
static void utf8ToWide(const char* s, wchar_t* out, size_t n) {
    size_t o = 0;
    if (n == 0) return;
    while (s != nullptr && *s != 0 && o + 1 < n) {
        unsigned char c = (unsigned char) *s;
        unsigned int cp;
        int extra;
        if (c < 0x80) { cp = c; extra = 0; }
        else if ((c >> 5) == 0x6) { cp = c & 0x1Fu; extra = 1; }
        else if ((c >> 4) == 0xE) { cp = c & 0x0Fu; extra = 2; }
        else if ((c >> 3) == 0x1E) { cp = c & 0x07u; extra = 3; }
        else { ++s; continue; }
        ++s;
        for (int i = 0; i < extra && *s != 0; ++i) {
            cp = (cp << 6) | ((unsigned char) *s & 0x3Fu);
            ++s;
        }
        out[o++] = (wchar_t) cp;
    }
    out[o] = 0;
}

// wchar_t(UTF-32/UTF-16) -> UTF-8：unrar 的 ANSI 名字在非中文 locale 下会转成空串，
// 所以中文名统一从 FileNameW 自己转，别用 FileName。
static std::string wideToUtf8(const wchar_t* w) {
    std::string out;
    if (w == nullptr) return out;
    for (size_t i = 0; w[i] != 0; ++i) {
        unsigned int cp = (unsigned int) w[i];
        if (cp < 0x80) {
            out += (char) cp;
        } else if (cp < 0x800) {
            out += (char) (0xC0 | (cp >> 6));
            out += (char) (0x80 | (cp & 0x3F));
        } else if (cp < 0x10000) {
            out += (char) (0xE0 | (cp >> 12));
            out += (char) (0x80 | ((cp >> 6) & 0x3F));
            out += (char) (0x80 | (cp & 0x3F));
        } else {
            out += (char) (0xF0 | (cp >> 18));
            out += (char) (0x80 | ((cp >> 12) & 0x3F));
            out += (char) (0x80 | ((cp >> 6) & 0x3F));
            out += (char) (0x80 | (cp & 0x3F));
        }
    }
    return out;
}

// 打开时要通过回调把密码交给 unrar：RAR5 的加密文件名在 open 阶段就要用密码，
// 光在 open 之后调 RARSetPassword 是拿不到文件名的（会读出一堆空名字）。
int CALLBACK openCallback(UINT msg, LPARAM userData, LPARAM p1, LPARAM p2) {
    const char* pwd = reinterpret_cast<const char*>(userData);
    if (pwd == nullptr) return 0;
    if (msg == UCM_NEEDPASSWORDW) {
        wchar_t* buf = reinterpret_cast<wchar_t*>(p1);
        size_t size = (size_t) p2;
        if (buf == nullptr || size == 0) return 0;
        wchar_t tmp[260];
        tmp[0] = 0;
        utf8ToWide(pwd, tmp, sizeof(tmp) / sizeof(tmp[0]));
        wcsncpy(buf, tmp, size - 1);
        buf[size - 1] = 0;
        memset(tmp, 0, sizeof(tmp));
        return 1;
    }
    if (msg == UCM_NEEDPASSWORD) {
        char* buf = reinterpret_cast<char*>(p1);
        size_t size = (size_t) p2;
        if (buf == nullptr || size == 0) return 0;
        strncpy(buf, pwd, size - 1);
        buf[size - 1] = '\0';
        return 1;
    }
    return 0;
}

struct OpenHolder {
    HANDLE h = nullptr;
    ~OpenHolder() {
        if (h) RARCloseArchive(h);
    }
};

int openArchive(const std::string& path, const std::string& pwd, int mode, OpenHolder& holder) {
    RAROpenArchiveDataEx data;
    memset(&data, 0, sizeof(data));
    data.ArcName = const_cast<char*>(path.c_str());
    data.OpenMode = mode;
    data.Callback = openCallback;
    data.UserData = (LPARAM) pwd.c_str();
    holder.h = RAROpenArchiveEx(&data);
    if (!holder.h) {
        return data.OpenResult ? (int) data.OpenResult : ERAR_EOPEN;
    }
    if (!pwd.empty()) RARSetPassword(holder.h, const_cast<char*>(pwd.c_str()));
    return 0;
}

}  // namespace

const char* unrar_error_text(int code) {
    switch (code) {
        case 0: return "ok";
        case ERAR_MISSING_PASSWORD: return "这个压缩包需要密码";
        case ERAR_BAD_PASSWORD: return "密码不正确，再试一次";
        case ERAR_BAD_ARCHIVE: return "压缩包已损坏";
        case ERAR_UNKNOWN_FORMAT: return "无法识别的压缩包格式";
        case ERAR_EOPEN: return "打不开这个文件";
        case ERAR_ECREATE: return "无法创建目标文件";
        case ERAR_EWRITE: return "写入失败";
        case ERAR_NO_MEMORY: return "内存不足";
        default: return "读取失败";
    }
}

int unrar_list(const std::string& path, const std::string& pwd, std::vector<UnrarEntry>& out) {
    ensureUtf8Locale();
    OpenHolder holder;
    int rc = openArchive(path, pwd, RAR_OM_LIST, holder);
    if (rc != 0) return rc;

    RARHeaderDataEx hd;
    for (;;) {
        memset(&hd, 0, sizeof(hd));
        int r = RARReadHeaderEx(holder.h, &hd);
        if (r != 0) {
            // 0 表示到末尾
            if (r == ERAR_END_ARCHIVE) return 0;
            return r;
        }
        UnrarEntry e;
        e.name = wideToUtf8(hd.FileNameW);
        e.size = (long long) hd.UnpSize;
        e.dir = (hd.Flags & RHDF_DIRECTORY) != 0;
        e.enc = (hd.Flags & RHDF_ENCRYPTED) != 0;
        if (!e.name.empty()) out.push_back(e);
        RARProcessFile(holder.h, RAR_SKIP, nullptr, nullptr);
    }
}

int unrar_extract(const std::string& path, const std::string& pwd, const std::string& destDir,
                  const std::string& onlyName, long long* bytes, int* count) {
    ensureUtf8Locale();
    std::string dest = destDir;
    if (!dest.empty() && dest.back() != '/') dest += '/';

    OpenHolder holder;
    int rc = openArchive(path, pwd, RAR_OM_EXTRACT, holder);
    if (rc != 0) return rc;

    RARHeaderDataEx hd;
    for (;;) {
        memset(&hd, 0, sizeof(hd));
        int r = RARReadHeaderEx(holder.h, &hd);
        if (r != 0) {
            if (r == ERAR_END_ARCHIVE) return 0;
            return r;
        }
        std::string name = wideToUtf8(hd.FileNameW);
        bool isDir = (hd.Flags & RHDF_DIRECTORY) != 0;
        bool want;
        if (onlyName.empty()) {
            want = true;
        } else {
            want = (name == onlyName) || (isDir && onlyName.rfind(name + "/", 0) == 0);
        }
        if (!want) {
            RARProcessFile(holder.h, RAR_SKIP, nullptr, nullptr);
            continue;
        }
        int pr = RARProcessFile(holder.h, RAR_EXTRACT, const_cast<char*>(dest.c_str()), nullptr);
        if (pr != 0) return pr;
        if (!isDir) {
            if (bytes) *bytes += (long long) hd.UnpSize;
            if (count) (*count)++;
        }
    }
}
