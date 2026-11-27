#pragma once

#include <string>
#include <vector>

namespace offline {
struct Candidate {
    std::string text;
    int span;
};

bool open(const std::string& shared, const std::string& user);
std::vector<Candidate> lookup(const std::string& pinyin);
}
