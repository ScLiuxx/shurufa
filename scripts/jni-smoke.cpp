#include "../app/src/main/cpp/rime_bridge.cpp"
#include <iostream>

namespace offline {
bool open(const std::string&, const std::string&) { return false; }
std::vector<Candidate> lookup(const std::string&) { return {}; }
}

namespace {
std::u16string converted;
jstring capture(JNIEnv*, const jchar* chars, jsize count) {
    converted.assign(reinterpret_cast<const char16_t*>(chars), count);
    return reinterpret_cast<jstring>(&converted);
}
}

int main() {
    JNINativeInterface_ functions{};
    functions.NewString = capture;
    JNIEnv environment{&functions};
    const std::vector<std::pair<std::string, std::u16string>> cases{
        {"你好", u"你好"}, {"abc", u"abc"}, {"😀", u"😀"},
        {std::string("\xf5\x80\x80\x80", 4), u"\ufffd\ufffd\ufffd\ufffd"},
        {std::string("\xe4\xb8", 2), u"\ufffd\ufffd"},
        {std::string("\xc0\x80", 2), u"\ufffd\ufffd"},
        {std::string("\xed\xa0\x80", 3), u"\ufffd\ufffd\ufffd"},
        {std::string("\xe4\x28\xa1", 3), u"\ufffd(\ufffd"},
    };
    for (const auto& item : cases) {
        java_string(&environment, item.first);
        if (converted != item.second) return 1;
    }
    std::cout << "JNI conversion: valid UTF-8, supplementary characters, and malformed sequences verified.\n";
}
