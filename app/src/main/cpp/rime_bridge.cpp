#include <jni.h>
#include "pinyin_engine.h"

#include <string>
#include <vector>

namespace {
std::string utf8(JNIEnv* env, jstring value) {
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
        const auto first = static_cast<unsigned char>(text[i++]);
        unsigned codepoint = first;
        int remaining = 0;
        if (first >= 0xf0) {
            codepoint = first & 0x07;
            remaining = 3;
        } else if (first >= 0xe0) {
            codepoint = first & 0x0f;
            remaining = 2;
        } else if (first >= 0xc0) {
            codepoint = first & 0x1f;
            remaining = 1;
        }
        while (remaining-- && i < text.size()) {
            codepoint = (codepoint << 6) | (static_cast<unsigned char>(text[i++]) & 0x3f);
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
Java_com_scliuxx_shurufa_RimeNative_open(JNIEnv* env, jobject, jstring shared, jstring user) {
    return offline::open(utf8(env, shared), utf8(env, user)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_scliuxx_shurufa_RimeNative_lookup(JNIEnv* env, jobject, jstring input) {
    const auto candidates = offline::lookup(utf8(env, input));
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
    }
    return result;
}
