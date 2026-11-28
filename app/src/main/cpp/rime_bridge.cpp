#include <jni.h>
#include "pinyin_engine.h"

#include <string>
#include <vector>

namespace {
std::string utf8(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* data = env->GetStringUTFChars(value, nullptr);
    if (!data) return {};
    std::string result(data);
    env->ReleaseStringUTFChars(value, data);
    return result;
}

jstring java_string(JNIEnv* env, const std::string& text) {
    // JNI's NewStringUTF interprets modified UTF-8. Rime emits standard UTF-8.
    std::vector<jchar> chars;
    for (size_t i = 0; i < text.size();) {
        const auto first = static_cast<unsigned char>(text[i]);
        unsigned codepoint = first;
        size_t count = 1;
        unsigned minimum = 0;
        if (first >= 0xf0 && first <= 0xf4) {
            codepoint = first & 0x07;
            count = 4;
            minimum = 0x10000;
        } else if (first >= 0xe0 && first <= 0xef) {
            codepoint = first & 0x0f;
            count = 3;
            minimum = 0x800;
        } else if (first >= 0xc2 && first <= 0xdf) {
            codepoint = first & 0x1f;
            count = 2;
            minimum = 0x80;
        }
        bool valid = (count > 1 || first < 0x80) && i + count <= text.size();
        for (size_t offset = 1; valid && offset < count; ++offset) {
            const auto next = static_cast<unsigned char>(text[i + offset]);
            valid = (next & 0xc0) == 0x80;
            codepoint = (codepoint << 6) | (next & 0x3f);
        }
        valid = valid && codepoint >= minimum && codepoint <= 0x10ffff &&
            !(codepoint >= 0xd800 && codepoint <= 0xdfff);
        if (valid) i += count;
        else {
            codepoint = 0xfffd;
            ++i;
        }
        if (codepoint > 0xffff) {
            codepoint -= 0x10000;
            chars.push_back(static_cast<jchar>(0xd800 + (codepoint >> 10)));
            chars.push_back(static_cast<jchar>(0xdc00 + (codepoint & 0x3ff)));
        } else {
            chars.push_back(static_cast<jchar>(codepoint));
        }
    }
    return env->NewString(chars.data(), static_cast<jsize>(chars.size()));
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_scliuxx_shurufa_RimeNative_open(JNIEnv* env, jobject, jstring shared, jstring user) try {
    if (!shared || !user) return JNI_FALSE;
    const auto shared_path = utf8(env, shared);
    if (env->ExceptionCheck()) return JNI_FALSE;
    const auto user_path = utf8(env, user);
    if (env->ExceptionCheck()) return JNI_FALSE;
    return offline::open(shared_path, user_path) ? JNI_TRUE : JNI_FALSE;
} catch (...) {
    return JNI_FALSE;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_scliuxx_shurufa_RimeNative_lookup(JNIEnv* env, jobject, jstring input) try {
    const auto raw = utf8(env, input);
    if (env->ExceptionCheck()) return nullptr;
    const auto candidates = offline::lookup(raw);
    const auto type = env->FindClass("com/scliuxx/shurufa/PinyinCandidate");
    if (!type) return nullptr;
    const auto create = env->GetMethodID(type, "<init>", "(Ljava/lang/String;I)V");
    if (!create) return nullptr;
    const auto result = env->NewObjectArray(static_cast<jsize>(candidates.size()), type, nullptr);
    if (!result) return nullptr;
    for (size_t i = 0; i < candidates.size(); ++i) {
        const auto& candidate = candidates[i];
        const auto text = java_string(env, candidate.text);
        if (!text) return nullptr;
        const auto item = env->NewObject(type, create, text, static_cast<jint>(candidate.span));
        env->DeleteLocalRef(text);
        if (!item) return nullptr;
        env->SetObjectArrayElement(result, static_cast<jsize>(i), item);
        env->DeleteLocalRef(item);
        if (env->ExceptionCheck()) return nullptr;
    }
    return result;
} catch (...) {
    return nullptr;
}
