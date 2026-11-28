#include "pinyin_engine.h"

#include <rime/menu.h>
#include <rime_api.h>
#include <algorithm>
#include <mutex>

namespace {
RimeApi* api = rime_get_api();
RimeSessionId session = 0;
std::string shared_path;
std::string private_path;
// Startup probes lookup(), so this also protects that nested access.
std::recursive_mutex session_mutex;

bool personal_learning_is_off() {
    RimeConfig schema{};
    if (!api->schema_open("luna_pinyin_simp", &schema)) return false;
    Bool enabled = True;
    const auto present = api->config_get_bool(&schema, "translator/enable_user_dict", &enabled);
    api->config_close(&schema);
    return present && !enabled;
}
}

namespace offline {
bool open(const std::string& shared, const std::string& user) {
    const std::lock_guard<std::recursive_mutex> lock(session_mutex);
    if (session) return true;
    shared_path = shared;
    private_path = user;
    RIME_STRUCT(RimeTraits, traits);
    traits.shared_data_dir = shared_path.c_str();
    traits.user_data_dir = private_path.c_str();
    traits.distribution_name = "Shurufa";
    traits.distribution_code_name = "shurufa";
    traits.distribution_version = "1";
    traits.app_name = "rime.shurufa";
    api->setup(&traits);
    api->initialize(&traits);
    if (api->start_maintenance(False)) api->join_maintenance_thread();
    if (personal_learning_is_off()) {
        session = api->create_session();
        if (session && api->select_schema(session, "luna_pinyin_simp")) {
            api->set_option(session, "zh_hans", True);
            api->set_option(session, "ascii_mode", False);
            api->set_option(session, "full_shape", False);
            if (!lookup("nihao").empty()) return true;
        }
    }
    if (session) api->destroy_session(session);
    session = 0;
    api->finalize();
    return false;
}

std::vector<Candidate> lookup(const std::string& pinyin) {
    const std::lock_guard<std::recursive_mutex> lock(session_mutex);
    std::vector<Candidate> candidates;
    if (!session || pinyin.empty() || pinyin.size() > 64 ||
        !std::all_of(pinyin.begin(), pinyin.end(), [](char c) { return (c >= 'a' && c <= 'z') || c == '\''; })) return candidates;
    api->clear_composition(session);
    if (api->set_input(session, pinyin.c_str())) {
        RimeCandidateListIterator iterator{};
        if (api->candidate_list_begin(session, &iterator)) {
            // The pinned Rime iterator wraps a Menu. Candidate ranges let the frontend
            // preserve any unselected trailing pinyin when a user chooses a shorter word.
            const auto menu = static_cast<rime::Menu*>(iterator.ptr);
            for (size_t index = 0; index < 72; ++index) {
                const auto candidate = menu->GetCandidateAt(index);
                if (!candidate) break;
                const auto end = candidate->end();
                if (candidate->start() == 0 && end > 0 && end <= pinyin.size()) {
                    candidates.push_back({candidate->text(), static_cast<int>(end)});
                }
            }
            api->candidate_list_end(&iterator);
        }
    }
    api->clear_composition(session);
    return candidates;
}
}
