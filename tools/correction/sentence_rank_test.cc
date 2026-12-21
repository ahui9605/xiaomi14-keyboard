// 在电脑上回放真实雾凇 Query、键位几何、显式注音词典与随包语法模型。
#include <algorithm>
#include <array>
#include <cassert>
#include <chrono>
#include <cmath>
#include <fstream>
#include <functional>
#include <iostream>
#include <map>
#include <memory>
#include <random>
#include <set>
#include <sstream>
#include <string_view>
#include <unordered_map>
#include <darts.h>
#include <utf8.h>

namespace rime {
using Code = std::vector<int>;
#include "config.inc"
}  // namespace rime
#include "ice_decoder.h"

using namespace std;
using namespace rime;
using namespace rime::ice;

namespace rime {
namespace grammar {
constexpr int kMaxEncodedUnicode = 8;
}
struct GramDb {
  using Match = Darts::DoubleArray::result_pair_type;
  static constexpr int kMaxResults = 8;
  static constexpr double kValueScale = 10000;
  unique_ptr<Darts::DoubleArray> trie_ = make_unique<Darts::DoubleArray>();
  vector<unsigned> image;
  GramDb() {
    ifstream in("app/src/main/assets/gram/XimeGboard.gram", ios::binary);
    char format[32];
    uint32_t checksum, units, offset;
    in.read(format, 32);
    in.read(reinterpret_cast<char*>(&checksum), 4);
    in.read(reinterpret_cast<char*>(&units), 4);
    in.read(reinterpret_cast<char*>(&offset), 4);
    assert(in && string(format, 17) == "Rime::Grammar/1.0" && units > 0);
    in.seekg(40 + offset);
    image.resize(units);
    in.read(reinterpret_cast<char*>(image.data()), units * 4);
    assert(in);
    trie_->set_array(image.data(), units);
  }
  int Lookup(const string&, const string&, Match*);
};
struct Octagram {
  unique_ptr<GramDb> db_ = make_unique<GramDb>();
  struct Profile {
    int collocation_max_length = 5, collocation_min_length = 2;
    double collocation_penalty = -12, non_collocation_penalty = -12;
    double weak_collocation_penalty = -24, rear_penalty = -18;
  } profile;
  Profile* config_ = &profile;
  double Query(const string& context, const string& word, bool is_rear);
};
#define DLOG(level) if (false) std::cerr
#include "gram.inc"
#undef DLOG
}  // namespace rime

struct Syllable { int id; string spelling; };
#include "query_adapter.inc"
#include "replay.inc"
#include "blind.inc"

// 同时覆盖整格上报和 1200×466 键盘中带间隙的键帽矩形。
void Geometry(float height, bool spaced = false) {
  array<float, 52> centers{}, sizes{};
  int row = 0;
  for (string keys : {"qwertyuiop", "asdfghjkl", "zxcvbnm"}) {
    float pitch = row == 2 ? (spaced ? 122.f : 122.5f) : 120.f;
    float start = row == 2 ? (spaced ? 236.f : 233.5f) : (row == 1 ? 120.f : 60.f);
    for (char c : keys) {
      int j = 2 * (c - 'a');
      centers[j] = start / 1200;
      centers[j + 1] = spaced ? (78.5f + row * height) / 466 : (row + .5f) * height / 1000;
      sizes[j] = (spaced ? 110.f : pitch) / 1200;
      sizes[j + 1] = spaced ? 129.f / 466 : height / 1000;
      start += pitch;
    }
    ++row;
  }
  correction::SetKeyGeometry(centers.data(), sizes.data(), 52);
}


void Load(offline::CorrectionTranslator& tr) {
  unordered_map<string, int> ids;
  for (string name : {"8105", "41448", "base", "ext", "others"}) {
    ifstream in("app/src/main/assets/rime/cn_dicts/" + name + ".dict.yaml");
    assert(in);
    string line;
    while (getline(in, line)) {
      if (line.empty() || line.front() == '#') continue;
      auto i = line.find('\t'), j = line.find('\t', i + 1);
      if (i == string::npos || j == string::npos) continue;
      auto spelling = line.substr(i + 1, j - i - 1);
      double freq = atof(line.c_str() + j + 1);
      if (freq <= 0 || count(spelling.begin(), spelling.end(), ' ') >= kMaxWord) continue;
      istringstream parts(spelling);
      uint64_t key = 1;
      for (string s; parts >> s;) {
        auto it = ids.emplace(s, int(ids.size())).first;
        key = (key << 10) | it->second;
      }
      auto& words = tr.words[key];
      string text = line.substr(0, i);
      auto found = find_if(words.begin(), words.end(), [&](auto& w) { return w.text == text; });
      if (found == words.end()) words.push_back({text, log(freq)});
      else found->log_freq = max(found->log_freq, log(freq));
      stable_sort(words.begin(), words.end(), [](auto& a, auto& b) {
        return a.log_freq > b.log_freq;
      });
      if (words.size() > 3) words.resize(3);
    }
  }
  assert(ids.size() >= 400 && ids.size() < 1024);
  for (const auto& [s, id] : ids) {
    auto& entries = tr.words[1024 + id];
    tr.ice_trie_->Add(id, s, entries.empty() ? 0. : entries.front().log_freq);
  }
  cout << "syllables=" << ids.size() << " phrases=" << tr.words.size() << endl;
}

void TestBounds() {
  struct Probe {
    map<pair<string, string>, int> calls;
    double Query(const string& history, const string& c, bool rear) {
      assert(!rear && utf8::is_valid(history.begin(), history.end()));
      assert(utf8::is_valid(c.begin(), c.end()) && utf8::distance(c.begin(), c.end()) == 1);
      assert(utf8::distance(history.begin(), history.end()) <= 4);
      ++calls[{history, c}];
      return history.empty() ? -12. : -6.;
    }
  } model;
  Trie trie;
  trie.Add(0, "ba", 12);
  auto lookup = [](const Code& ids) -> Words {
    if (ids.size() == 1) return {{"\U00020000", 12}};
    return {};
  };
  auto no_user = [](const State&, vector<Sentence>&) {};
  string code;
  for (int n = 1; n <= 14; ++n) {
    code += "ba";
    auto taps = Scatter{}.taps(code, false);
    Decoder decoder(lookup, &model);
    model.calls.clear();
    decoder.Decode(trie, code, taps, trie.Inspect(code), no_user);
    for (const auto& [key, count] : model.calls) assert(count == 1);
  }
  assert(model.calls.count({"\U00020000\U00020000\U00020000\U00020000", "\U00020000"}));
  assert(model.calls.size() <= kMaxGram);

  auto score = [&](const string& text) {
    auto word = [&](const Code&) -> Words { return {{text, 12}}; };
    Decoder decoder(word, &model);
    model.calls.clear();
    decoder.Decode(trie, "ba", Scatter{}.taps("ba", false), trie.Inspect("ba"), no_user);
  };
  for (string bad : {"\x80", "\xbf", "\xc2", "\xe4\xb8", "\xf0\x90\x80",
                     "\xc0\x80", "\xc1\xbf", "\xe0\x9f\xbf", "\xf0\x8f\xbf\xbf",
                     "\xed\xa0\x80", "\xed\xbf\xbf", "\xf4\x90\x80\x80",
                     "\xf5\x80\x80\x80", "\xff", "\xe4\x41\x80", "\xf0\x90\x80!"}) {
    assert(!Utf8Width(bad));
    score("合法前缀" + bad);
    assert(model.calls.empty());
    score(bad + "后缀");
    assert(model.calls.empty());
  }
  score("A¢中\U00020000😀!");
  assert(model.calls.size() == 10);
  assert(model.calls.count({"A¢中\U00020000", "😀"}));
  assert(model.calls.count({"¢中\U00020000😀", "!"}));
  cout << "UTF-8 invalid queries=0, mixed 1-4 byte history OK" << endl;
}


int main() {
  TestBounds();
  offline::CorrectionTranslator tr;
  auto& prism = tr.dict_->index;
  auto& english = tr.english_->index;
  auto& mixed = tr.mixed_->index;
  vector<pair<string, string>> samples;
  vector<string> short_english, short_mixed;
  string group, sample;
  while (cin >> group >> sample) {
    if (group == "spelling") prism.keys.insert(sample);
    else if (group == "english") english.keys.insert(sample);
    else if (group == "short_en") short_english.push_back(sample);
    else {
      if (group == "cn_en") {
        mixed.keys.insert(sample);
        if (sample.size() <= 7) short_mixed.push_back(sample);
      }
      samples.emplace_back(group, sample);
    }
  }
  tr.config_.enable = true;
  Load(tr);
  Geometry(214);
  offline::TestUser();
  auto& trie = *tr.ice_trie_;
  vector<Syllable> spellings;
  for (int i = 0; i < int(trie.names.size()); ++i) spellings.push_back({i, trie.names[i]});
  for (string s : {"jv", "ju", "lue", "lve", "nue", "nve", "qv", "xv"})
    assert(trie.Inspect(s).single);
  assert(trie.Inspect("mi").reading == Reading::FullExtendable);
  assert(trie.Inspect("sjenme").reading == Reading::Broken);
  assert(trie.Inspect("henhap").reading == Reading::PrefixOnly);
  assert(abs(tr.grammar_->Query("什", "么", false) -
             tr.grammar_->Query("", "么", false) - 9.9819) < .001);
  auto query = [&](const string& code, const vector<TapInfo>& taps) {
    return offline::Run(tr, code, taps);
  };
  auto run = [&](string code, int bias = -1, float dx = -.45f) {
    auto taps = Scatter{}.taps(code, false);
    if (bias >= 0) taps.at(bias).off_x = dx;
    return query(code, taps);
  };
  for (int n = 2; n <= 28; ++n) assert(Budget(n) == (n <= 4 ? 1 : n <= 12 ? 2 : 3));
  for (float height : {155.f, 236.f, 214.f}) {
    Geometry(height);
    auto d = correction::KeyOffset('s' - 'a', 'w' - 'a');
    assert(abs(d.x + .5) < 1e-6 && abs(d.y + 1) < 1e-6);
    int pairs = 0;
    for (string row : {"qwertyuiop", "asdfghjkl", "zxcvbnm"}) {
      for (size_t j = 1; j < row.size(); ++j) {
        for (int dir : {-1, 1}) {
          char a = row[j - (dir == 1)], b = row[j - (dir == -1)];
          auto delta = correction::KeyOffset(a - 'a', b - 'a');
          auto grid = correction::GridForKey(a - 'a');
          assert(abs(ScoreTouch({a, .45f * dir, 0, true}, delta, grid.cap).log_ratio + .978933) < .0001);
          ++pairs;
        }
      }
    }
    assert(pairs == 46);
    assert(run("nihso", 3).Position("你好"));
  }

  Geometry(155, true);
  auto touch = [](char from, char to, float x, float y) {
    auto grid = correction::GridForKey(from - 'a');
    return ScoreTouch({from, x, y, true}, grid.delta[to - 'a'], grid.cap).touch;
  };
  auto grid = correction::GridForKey('m' - 'a');
  assert(abs(grid.cap.x - 110.f / 122) < 1e-6 && abs(grid.cap.y - 129.f / 155) < 1e-6);
  assert(abs(grid.delta['n' - 'a'].x + 1) < 1e-6);
  assert(abs(grid.delta['j' - 'a'].y + 1) < 1e-6);
  for (float x : {-.31f, -.15f, 0.f, .15f, .31f}) {
    auto hit = run("mi", 0, x);
    assert(hit.first.empty() && hit.second.empty());
    for (float y : {-.27f, -.15f, 0.f, .15f, .27f})
      for (char a = 'a'; a <= 'z'; ++a)
        for (char b = 'a'; b <= 'z'; ++b)
          assert(!touch(a, b, x, y));
  }
  for (float px : {42.f, 48.f}) {
    auto score = ScoreTouch({'m', -px / 110, 0, true}, grid.delta['n' - 'a'], grid.cap);
    assert(abs(score.physical - (px / 122 - .5) / (.226 * .226)) < 1e-5);
    auto hit = run("mi", 0, -px / 110);
    assert(hit.first.empty() && hit.second == "你");
  }
  assert(run("mi", 0, -.49f).Position("你") == 1);
  for (float px : {42.f, 45.f}) {
    auto hit = run("mihao", 0, -px / 110);
    assert(hit.Position("你好") && hit.first != "美好");
  }
  double left = 0, down = 0;
  for (float off : {.35f, .40f, .45f}) {
    assert(touch('m', 'n', -off, 0) > left && !touch('m', 'n', off, 0));
    assert(touch('j', 'n', 0, off) > down && !touch('j', 'n', 0, -off));
    assert(touch('n', 'j', 0, -off) > 0);
    assert(touch('e', 'd', 0, off) > 0 && touch('e', 's', 0, off) > 0);
    assert(touch('e', 'd', .5f * off, off) > 0 && touch('e', 's', -.5f * off, off) > 0);
    left = touch('m', 'n', -off, 0);
    down = touch('j', 'n', 0, off);
  }
  auto taps = Scatter{}.taps("ei", false);
  taps[0].off_y = .4f;
  auto paths = Lattice(trie, "ei", taps, Reading::Full).Search([](const State&) { return 0.f; });
  for (string target : {"si", "di"}) {
    assert(any_of(paths.begin(), paths.end(), [&](const State& s) {
      return s.count == 1 && trie.names[s.ids[0]] == target && s.channel.touch > 0;
    }));
  }
  cout << "phone gap: center, horizontal, vertical and diagonal OK" << endl;
  ReplayUnfinished(query, spellings);
  Geometry(214);

  struct Example { string code, want; int bias = -1, position = 0; };
  const Example examples[] = {
      {"mi", "你", 0, 1}, {"mihao", "你好", 0, 1}, {"mimen", "你们", 0, 1},
      {"shenmo", "什么", -1, 1}, {"nihaao", "你好", -1, 1}, {"shenmme", "什么", -1, 1},
      {"jeyi", "可以", -1, 1}, {"xianzsi", "现在", -1, 1},
      {"zgende", "真的", -1, 1}, {"kensing", "肯定", -1, 1},
      {"mishuo", "你说", 0}, {"mizai", "你在", 0}, {"sjenme", "什么", -1, 1},
      {"senme", "什么", -1, 1}, {"wmen", "我们", -1, 2}, {"zhdao", "知道", -1, 2},
      {"xanzai", "现在"}, {"sshenme", "什么"}, {"shjenme", "什么", -1, 1},
      {"nihaoo", "你好", -1, 2}, {"wpo", "我"}, {"ow", "我"},
      {"laing", "两"}, {"nhiao", "你好", -1, 1}, {"nhaio", "你好"},
      {"nihso", "你好", -1, 1}, {"wobiwingchu", "我不清楚", -1, 1},
      {"wobiwingchuniyaozuoshenme", "我不清楚你要做什么", -1, 1},
      {"ceshijinxingyixiacedhi", "测试进行一下测试"},
      {"jintiantianqihenhap", "今天天气很好", -1, 2},
      {"wobiqingchu", "我不清楚"}, {"wobiqingchu", "我不清楚", 3}};
  for (const auto& item : examples) {
    auto hit = run(item.code, item.bias);
    int pos = hit.Position(item.want);
    cout << item.code << " bias=" << item.bias << " position=" << pos << " first="
         << hit.first << " second=" << hit.second << " calls=" << tr.calls << endl;
    assert(pos && (!item.position || item.position == pos));
  }
  auto yamen = run("yamen");
  cout << "center yamen first=" << yamen.first << " second=" << yamen.second << endl;
  assert(yamen.first.empty());  // 原码命中高频整词“衙门”。
  auto weak = run("mi", 0, -.40f);
  cout << "mi dx=-0.40 first=" << weak.first << " second=" << weak.second << endl;
  assert(weak.Position("你") == 2);
  assert(run("ti", 0, .45f).first.empty());
  assert(run("lan", 0, -.49f).first.empty());
  assert(run("nishu").first.empty());
  for (string code : {"mi", "mihao", "mimen"}) {
    auto hit = run(code);
    cout << "center " << code << " first=" << hit.first << " second=" << hit.second << endl;
  }
  assert(run("mihao").Position("你好") == 1);
  assert(run("mimen").Position("你们") == 1);
  for (string code : {"wmen", "zhdao"})
    assert(offline::IceAbbreviation(code, prism, trie, false) == Abbreviation::Embedded);
  auto& memory = offline::CorrectionPriors::Instance().memory_code;
  auto check_memory = [&](const string& code, bool expected) {
    run(code);
    cout << code << " allowsMemory=" << (memory == code) << endl;
    assert(expected ? memory == code : memory.empty());
  };
  for (string code : {"mi", "mihao", "mimen", "shenmo", "wmen", "zhdao", "nihao", "nihaoo", "henhap"})
    check_memory(code, true);
  for (string code : {"hello", "test", "keyboard", "keyboar", "iosbanben", "aaaa", "zh"})
    check_memory(code, false);
  assert(trie.Inspect("zh").reading == Reading::PrefixOnly);
  assert(!trie.Inspect("zh").AllowsMemory(2));
  for (string code : {"mi", "nihao", "zhongguo", "ceshi", "mingtian", "xiexie"}) {
    auto hit = run(code);
    assert(hit.first.empty() && hit.second.empty());
  }
  for (string code : {"me", "he", "to", "no", "in", "on", "is", "it", "an", "at", "do",
                      "go", "so", "we", "be", "as", "or", "of", "something", "keyboard",
                      "children", "nizaigansm", "zheshiyg", "iosbanben", "wozjidaole",
                      "wobiwingchuniyaozuoshenm", "jintiantianq", "wozhidap", "zhezhongchifam",
                      "henhap", "woxiangqvlvyou", "dhidhidhi", "mingtianyiwiquvhifsm",
                      "zzzzzzzzzz", "aaaaaaaawi", "tiantiankianmiantiantianliaotian"}) {
    auto hit = run(code);
    if (!hit.first.empty()) cout << "guard " << code << " => " << hit.first << endl;
    assert(hit.first.empty());
  }
  for (string code : {"mingtian'jian", "mingtianJIAN", "a", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    assert(run(code).first.empty() && !tr.calls);
  assert(run("kaishishijian", 2, .31f).first.empty());
  assert(run("shougoufuwu", 4, .31f).first.empty());
  auto cross = Scatter{}.taps("shiyongqiye", false);
  cross[3].off_x = -.14f;
  cross[3].off_y = .28f;
  assert(query("shiyongqiye", cross).first.empty());
  assert(query("sjenme", {}).first.empty());
  assert(query("sjenme", Scatter{}.taps("shenme", false)).first.empty());
  assert(run("mi", 0, -INFINITY).second.empty());
  assert(run("mi", 0, .45f).second.empty());
  tr.user_dict_->live = "zhi dao";
  tr.user_dict_->chosen = "指导";
  assert(run("zhdao").Position("指导"));
  tr.user_dict_->remaining = 1;
  assert(run("zhdao").Position("知道"));
  tr.user_dict_->remaining = 0;
  tr.user_dict_->live.clear();
  tr.user_dict_->learned = true;
  assert(run("senme").first.empty() && run("sjenme").first.empty());
  assert(memory.empty());
  tr.user_dict_->learned = false;
  tr.config_.enable = false;
  assert(run("sjenme").first.empty() && !tr.calls);
  tr.config_.enable = true;
  tr.config_.max_candidates = 0;
  assert(run("senme").first.empty() && !tr.calls);
  tr.config_.max_candidates = 1;
  assert(run("wobiwingchu").second.empty());
  tr.config_.max_candidates = 3;
  for (auto* index : {&english, &mixed}) {
    assert(index->keys.insert("senme").second);
    assert(run("senme").first.empty() && !tr.calls);
    index->keys.erase("senme");
  }
  assert(mixed.keys.insert("senmex").second);
  assert(run("senme").first == "什么");
  mixed.keys.erase("senmex");
  auto model = std::move(tr.grammar_);
  assert(run("sjenme").Position("什么"));
  assert(run("mi", 0).Position("你") == 2);
  tr.grammar_ = std::move(model);

  ifstream tsv("tools/correction/sentences.tsv");
  int rows[3]{}, prefixes = 0, wrong = 0, errors = 0;
  string code, expected;
  while (tsv >> code >> expected >> errors) {
    assert(errors >= 0 && errors <= 2);
    ++rows[errors];
    auto valid = [&](const string& s, bool prefix) {
      auto match = [&](const string& target) {
        return prefix ? target.find(s) == 0 : target == s;
      };
      return match(expected) || (expected == "测试进行以下测试" && match("测试进行一下测试"));
    };
    for (size_t n = 1; n < code.size(); ++n) {
      ++prefixes;
      auto raw = code.substr(0, n);
      auto hit = run(raw);
      if (!hit.first.empty() && (!errors || !valid(hit.first, true))) {
        ++wrong;
        cout << "bad sentence prefix " << raw << " => " << hit.first << endl;
      }
    }
    auto hit = run(code);
    assert(errors ? valid(hit.first, false) || valid(hit.second, false) : hit.first.empty());
  }
  cout << "TSV=10/10 wrong_prefix=" << wrong << "/" << prefixes << endl;
  assert(rows[0] == 5 && rows[1] == 3 && rows[2] == 2);
  assert(wrong == 0);
  Blind(tr);
  map<string, int> counts, changed;
  int prefixes_checked = 0, prefix_changes = 0;
  for (const auto& [name, code] : samples) {
    if ((name == "en" || name == "cn_en") &&
        code.find_first_not_of("abcdefghijklmnopqrstuvwxyz") == string::npos) {
      for (size_t n = 8; n < code.size(); ++n) {
        ++prefixes_checked;
        auto prefix = code.substr(0, n);
        if (!run(prefix).first.empty() && ++prefix_changes <= 10)
          cout << "dictionary prefix " << prefix << endl;
      }
    }
    ++counts[name];
    auto hit = run(code);
    if (!hit.first.empty() && ++changed[name] <= 3)
      cout << name << " " << code << " => " << hit.first << endl;
  }
  cout << "long dictionary prefixes=" << prefix_changes << "/" << prefixes_checked << endl;
  assert(prefixes_checked && prefix_changes * 100 < prefixes_checked);
  for (const auto& [name, count] : counts)
    cout << name << " first=" << changed[name] << "/" << count << endl;
  assert(counts["en"] == 3000 && counts["cn_en"] == 1001 &&
         counts["initials"] == 2000 && counts["mixed"] == 2000);
  assert(short_english.size() == 2000 && short_mixed.size() == 620);
  ReplayShort(query, short_english, "short English");
  ReplayShort(query, short_mixed, "short cn_en");
  ReplayUnfinished(query, spellings);
  Replay(query, 532);
  Replay(query, 20261217);
  for (const auto& [name, count] : counts) assert(!changed[name]);
}
