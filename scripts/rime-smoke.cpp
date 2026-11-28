#include "../app/src/main/cpp/pinyin_engine.h"

#include <algorithm>
#include <filesystem>
#include <iostream>
#include <string>

int main(int argc, char** argv) {
    if (argc != 3) return 2;
    if (!offline::open(argv[1], argv[2])) {
        std::cerr << "Offline dictionary startup failed\n";
        return 1;
    }
    const auto hello = offline::lookup("nihao");
    const auto sentence = offline::lookup("woaizhongguo");
    const auto simplified = offline::lookup("xuexi");
    if (!offline::lookup(std::string(65, 'a')).empty() || !offline::lookup("Nihao").empty() ||
        !offline::lookup("ni/hao").empty()) {
        std::cerr << "Invalid native input was accepted\n";
        return 1;
    }
    const auto has = [](const auto& candidates, const std::string& text, int span) {
        return std::any_of(candidates.begin(), candidates.end(), [&](const auto& candidate) {
            return candidate.text == text && candidate.span == span;
        });
    };
    if (!has(hello, "你好", 5) || !has(hello, "你", 2) ||
        !has(sentence, "我爱中国", 12) || !has(simplified, "学习", 5)) {
        for (const auto* group : {&hello, &sentence, &simplified}) {
            for (const auto& item : *group) std::cerr << item.text << ':' << item.span << ' ';
            std::cerr << '\n';
        }
        return 1;
    }
    for (const auto& entry : std::filesystem::recursive_directory_iterator(argv[2])) {
        const auto name = entry.path().filename().string();
        if (name.find("userdb") != std::string::npos || name.find("sync") != std::string::npos) {
            std::cerr << "Unexpected native learning file: " << name << '\n';
            return 1;
        }
    }
    std::cout << "Offline Rime: simplified output, phrases, sentences, partial selection, and no userdb.\n";
}
