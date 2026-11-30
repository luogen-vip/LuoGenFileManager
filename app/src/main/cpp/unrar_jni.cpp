#include <jni.h>
#include <string>
#include <vector>
#include "unrar_core.hpp"

static std::string fromJava(JNIEnv* env, jstring s) {
    if (s == nullptr) return "";
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c == nullptr ? "" : c;
    if (c != nullptr) env->ReleaseStringUTFChars(s, c);
    return out;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_luogen_filehub_data_Unrar_nativeList(JNIEnv* env, jclass, jstring jpath, jstring jpwd) {
    std::string path = fromJava(env, jpath);
    std::string pwd = fromJava(env, jpwd);
    std::vector<UnrarEntry> entries;
    int rc = unrar_list(path, pwd, entries);

    jclass strCls = env->FindClass("java/lang/String");
    jobjectArray arr = env->NewObjectArray((jsize) entries.size() + 1, strCls, nullptr);
    std::string head = rc == 0 ? "0" : std::to_string(rc);
    env->SetObjectArrayElement(arr, 0, env->NewStringUTF(head.c_str()));
    for (size_t i = 0; i < entries.size(); ++i) {
        char sizeBuf[32];
        snprintf(sizeBuf, sizeof(sizeBuf), "%lld", entries[i].size);
        std::string item = entries[i].name;
        item += '\u0001';
        item += sizeBuf;
        item += '\u0001';
        item += entries[i].dir ? "1" : "0";
        item += '\u0001';
        item += entries[i].enc ? "1" : "0";
        env->SetObjectArrayElement(arr, (jsize) i + 1, env->NewStringUTF(item.c_str()));
    }
    return arr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_luogen_filehub_data_Unrar_nativeExtract(JNIEnv* env, jclass, jstring jpath, jstring jpwd,
                                                 jstring jdest, jstring jonly) {
    std::string path = fromJava(env, jpath);
    std::string pwd = fromJava(env, jpwd);
    std::string dest = fromJava(env, jdest);
    std::string only = fromJava(env, jonly);
    long long bytes = 0;
    int count = 0;
    int rc = unrar_extract(path, pwd, dest, only, &bytes, &count);
    std::string res = std::to_string(rc) + "\u0001" + std::to_string(bytes) + "\u0001" + std::to_string(count);
    return env->NewStringUTF(res.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_luogen_filehub_data_Unrar_nativeErrorText(JNIEnv* env, jclass, jint code) {
    return env->NewStringUTF(unrar_error_text(code));
}
