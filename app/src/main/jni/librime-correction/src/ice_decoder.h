#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

#include "correction_geometry.h"

namespace rime::ice {

constexpr int kMaxLength = 28;
constexpr int kMaxLookups = 1400;
constexpr int kMaxGram = 384;
constexpr double kLogScale = 18.420680743952367;  // ln(10^8)
constexpr double kBoundaryCost = 0.8;
constexpr int kMaxWord = 6;

inline int Budget(int n) { return n <= 4 ? 1 : n <= 12 ? 2 : 3; }

enum class Reading { Full, FullExtendable, PrefixOnly, Broken };

enum class Abbreviation { None, Embedded, Trailing };

struct Evidence {
  Reading reading = Reading::Broken;
  bool single = false;
  Abbreviation abbreviation = Abbreviation::None;
  bool english = false;
  bool english_prefix = false;
  bool learned = false;
  bool repeated = false;

  bool AllowsMemory(size_t length) const {
    return !english && !english_prefix && !learned && !repeated &&
           (length > 2 || reading != Reading::PrefixOnly);
  }

  bool full() const {
    return reading == Reading::Full || reading == Reading::FullExtendable;
  }
};

struct Node {
  std::array<uint16_t, 26> next{};
  std::string children;
  int id = -1;
  char last = 0;
  float prior = -3;
};

class Trie {
 public:
  void Add(int id, std::string s, double log_freq) {
    if (s.empty() || s.size() > 6 || id < 0 || id >= 1024 ||
        s.find_first_not_of("abcdefghijklmnopqrstuvwxyz") != std::string::npos ||
        s == "hm" || s == "m" || s == "n" || s == "ng")
      return;
    if (id >= int(names.size())) names.resize(id + 1);
    names[id] = s;
    AddForm(id, s, log_freq);
    if (s.size() >= 2 && (s[1] == 'u' || s[1] == 'v') &&
        (std::string_view("jqxy").find(s[0]) != std::string_view::npos ||
         ((s[0] == 'n' || s[0] == 'l') && s.size() == 3 && s[2] == 'e'))) {
      s[1] = s[1] == 'v' ? 'u' : 'v';
      AddForm(id, s, log_freq);
    }
  }

  Evidence Inspect(const std::string& code) const {
    std::array<bool, kMaxLength + 1> reached{};
    reached[0] = true;
    Evidence result;
    bool extendable = false;
    for (size_t start = 0; start < code.size(); ++start) {
      if (!reached[start]) continue;
      int node = 0;
      for (size_t j = start; j < code.size(); ++j) {
        node = nodes[node].next[code[j] - 'a'];
        if (!node) break;
        if (nodes[node].id >= 0) {
          reached[j + 1] = true;
          if (!start && j + 1 == code.size()) result.single = true;
        }
        if (j + 1 == code.size() && !nodes[node].children.empty()) extendable = true;
      }
    }
    if (reached[code.size()])
      result.reading = extendable ? Reading::FullExtendable : Reading::Full;
    else if (extendable)
      result.reading = Reading::PrefixOnly;
    return result;
  }

  std::vector<Node> nodes{1};
  std::vector<std::string> names;

 private:
  void AddForm(int id, const std::string& s, double log_freq) {
    int i = 0;
    for (char c : s) {
      if (!nodes[i].next[c - 'a']) {
        nodes[i].next[c - 'a'] = uint16_t(nodes.size());
        nodes[i].children += c;
        nodes.emplace_back();
        nodes.back().last = c;
      }
      i = nodes[i].next[c - 'a'];
    }
    nodes[i].id = id;
    // 粗排只用平滑后的单音节先验，词频和分词在精排统一计算。
    nodes[i].prior = float(-1.25 + .16 * std::clamp(log_freq - 15., -9., 2.));
  }
};

struct TouchScore {
  double log_ratio = -INFINITY;
  double touch = 0;
  double physical = -INFINITY;
};

constexpr double kSigmaX = .226, kSigmaY = .164;

inline double LogRatio(double x, double y, correction::KeyGeom delta,
                       double sx = kSigmaX, double sy = kSigmaY) {
  return delta.x * (x - .5 * delta.x) / (sx * sx) +
         delta.y * (y - .5 * delta.y) / (sy * sy);
}

inline TouchScore ScoreTouch(const TapInfo& tap, correction::KeyGeom delta,
                             correction::KeyGeom cap) {
  if (!tap.has_offset || !std::isfinite(tap.off_x) || !std::isfinite(tap.off_y))
    return {};
  // 触点和键心距都用格距表示。间隙越大，边缘落点的方向不确定性越大。
  const double x = tap.off_x * cap.x, y = tap.off_y * cap.y;
  const double physical = LogRatio(x, y, delta);
  const bool same_row = std::abs(delta.y) < .5f;
  const double edge = std::abs(same_row ? tap.off_x : tap.off_y);
  // 中心区 0.15 加上个人校准的最大偏移 0.16，仍不产生方向证据。
  constexpr double start = .31f, end = .35f;
  if (edge <= start || delta.x * x + delta.y * y <= 0)
    return {physical, 0, physical};
  const double weight = std::min(1., (edge - start) / (end - start));
  const double gap_x = weight * std::max(0., 1. - cap.x);
  const double gap_y = weight * std::max(0., 1. - cap.y);
  const double sx = kSigmaX + gap_x, sy = kSigmaY + gap_y;
  const double g = LogRatio(x, y, delta, sx, sy);
  // 半个间隙是键帽边缘到两键中线的距离，折算到似然单位后放宽弱证据下限。
  const double margin = .5 * (same_row ? gap_x / (sx * sx) : gap_y / (sy * sy));
  const double touch = weight * std::clamp((g + 3. + margin) / (2. + margin), 0., 1.);
  return {g, touch, physical};
}

enum Edit : unsigned { Substitute = 1, Insert = 2, Delete = 4, Transpose = 8 };
struct Channel {
  double score = 0;
  double touch = 0;
  double coarse_bonus = 0;
  unsigned kinds = 0;
  int edits = 0;
  int last_edit = -1;
  bool strong_touch = false;
  bool structured = false;
  bool tail_repeat = false;

  void Add(Edit kind, double cost, bool local = false) {
    kinds |= kind;
    ++edits;
    score -= cost;
    structured |= local;
  }
};

struct State {
  Channel channel;
  std::array<uint16_t, kMaxLength + 3> ids{};
  int count = 0;
  int node = 0;
  float prior = 0;
  float rank = 0;
  bool new_syllable = false;
  bool extendable = false;
  bool Same(const State& b) const {
    return node == b.node && count == b.count &&
           std::equal(ids.begin(), ids.begin() + count, b.ids.begin());
  }
};

using Beam = std::vector<State>;
inline void Prune(Beam& beam, int width) {
  auto better = [](const State& a, const State& b) {
    if (a.rank != b.rank) return a.rank > b.rank;
    if (a.node != b.node) return a.node < b.node;
    if (a.count != b.count) return a.count < b.count;
    return a.ids < b.ids;
  };
  // 同音节串、同一未完音节只保留最强信道。分词和同音字尚未被固定。
  if (int(beam.size()) > 3 * width) {
    std::nth_element(beam.begin(), beam.begin() + 3 * width, beam.end(), better);
    beam.resize(3 * width);
  }
  std::sort(beam.begin(), beam.end(), better);
  int kept = 0;
  for (const auto& s : beam) {
    int j = 0;
    while (j < kept && !beam[j].Same(s)) ++j;
    if (j != kept) continue;
    beam[kept++] = s;
    if (kept == width) break;
  }
  beam.resize(kept);
}

class Lattice {
 public:
  Lattice(const Trie& trie, const std::string& code, const std::vector<TapInfo>& taps,
          Reading reading)
      : trie_(trie), code_(code), n_(int(code.size())), budget_(Budget(n_)) {
    for (int i = 0; i < n_; ++i) {
      const int from = code[i] - 'a';
      const auto& t = taps[i];
      const auto grid = correction::GridForKey(from);
      for (int to = 0; to < 26; ++to) {
        const auto delta = grid.delta[to];
        constexpr float radius = correction::kNeighborRadius;
        if (to == from || delta.x * delta.x + delta.y * delta.y > radius * radius) continue;
        auto [g, touch, physical] = ScoreTouch(t, delta, grid.cap);
        // 断码的替换成本已有更低的上限，不再叠加间隙补偿。
        if (reading == Reading::Broken) g = physical;
        double floor = reading == Reading::Broken ? -2. : -4.5;
        neighbors_[i].push_back({char('a' + to),
            2. - std::clamp(g, floor, 3.) + (std::abs(delta.y) < .5f ? 0 : .55),
            touch, touch >= .75 && physical >= -1.5});
      }
    }
  }

  template<class Prior>
  Beam Search(Prior bigram) {
    Beam result;
    layers_[0][0].emplace_back();
    // 插入只增加编辑数，其他边严格向后。换位至多跨三键，滚动四层即可。
    for (int i = 0; i <= n_; ++i) {
      for (int e = 0; e <= budget_; ++e) {
        auto& beam = layers_[i % 4][e];
        if (beam.empty()) continue;
        constexpr int widths[] = {12, 28, 18, 8};
        Prune(beam, i == n_ ? (e == 3 ? 12 : 28) : widths[e]);
        for (auto& s : beam) {
          if (i != n_ && s.new_syllable && s.count >= 2)
            s.prior += bigram(s);
          s.new_syllable = false;
          if (i == n_) {
            if (!s.node && s.count) result.push_back(s);
          } else {
            Advance(s, i + 1, &code_[i], 1);
          }
          if (e < budget_) Expand(s, i);
        }
        beam.clear();
      }
    }
    return result;
  }

 private:
  struct Neighbor { char letter; double cost, touch; bool strong; };
  const Trie& trie_;
  const std::string& code_;
  const int n_, budget_;
  std::array<std::vector<Neighbor>, kMaxLength> neighbors_;
  std::array<std::array<Beam, 4>, 4> layers_;

  void Push(State s, int end) {
    const auto& node = trie_.nodes[s.node];
    if (s.node && node.children.empty()) return;
    // 预算用完后，下一个字母必须能接上当前边。
    if (s.channel.edits == budget_) {
      if (end == n_ ? s.node != 0 : !node.next[code_[end] - 'a']) return;
    }
    s.rank = float(s.channel.score + s.prior + s.channel.coarse_bonus + .5 * s.channel.touch);
    if (s.node) {
      s.rank -= .95f;
      if (end == n_ || !node.next[code_[end] - 'a']) s.rank -= 2.f;
    }
    layers_[end % 4][s.channel.edits].push_back(s);
  }

  // 逐字推进，换位输出的两个字母之间也允许结束音节并从根继续。
  void Advance(const State& state, int end, const char* letters, int length) {
    if (!length) return Push(state, end);
    const int next = trie_.nodes[state.node].next[*letters - 'a'];
    if (!next) return;
    State s = state;
    s.node = next;
    const auto& node = trie_.nodes[s.node];
    if (!node.children.empty()) Advance(s, end, letters + 1, length - 1);
    if (node.id >= 0) {
      s.ids[s.count++] = uint16_t(node.id);
      s.prior += node.prior;
      s.new_syllable = true;
      s.extendable = !node.children.empty();
      s.node = 0;
      Advance(s, end, letters + 1, length - 1);
    }
  }

  void Expand(State state, int i) {
    state.channel.last_edit = i;
    auto vowel = [](char c) {
      return std::string_view("aeiouv").find(c) != std::string_view::npos;
    };
    const auto& node = trie_.nodes[state.node];
    for (char c : node.children) {
      const auto& next = trie_.nodes[node.next[c - 'a']];
      if (state.channel.edits + 1 == budget_ && next.id < 0 &&
          (i == n_ || !next.next[code_[i] - 'a'])) continue;
      bool pair = (c == 'h' && (node.last == 'z' || node.last == 'c' || node.last == 's')) ||
                  (c == 'g' && node.last == 'n');
      bool compound = vowel(c) && (vowel(node.last) ||
                      (i < n_ && vowel(code_[i]) && next.next[code_[i] - 'a']));
      double bonus = pair ? .9 : compound ? .5 : 0.;
      State s = state;
      s.channel.Add(Insert, 4.4 - bonus + (i == n_ ? .7 : 0.), bonus > 0);
      Advance(s, i, &c, 1);
    }
    if (i == n_) return;
    const char a = code_[i];
    char prev = i ? code_[i - 1] : 0, b = i + 1 < n_ ? code_[i + 1] : 0;
    bool repeat = a == prev || a == b, scrape = false;
    // 末韵母 o/e 异读不属于物理邻键，仅召回一次替换的完整音节。
    if (i == n_ - 1 && state.count && !state.channel.edits && (a == 'o' || a == 'e')) {
      const char other = a == 'o' ? 'e' : 'o';
      if (node.next[other - 'a']) {
        State s = state;
        s.channel.Add(Substitute, 3.9);
        Advance(s, i + 1, &other, 1);
      }
    }
    for (const auto& key : neighbors_[i]) {
      scrape |= key.letter == prev || key.letter == b;
      if (!node.next[key.letter - 'a']) continue;
      State s = state;
      s.channel.Add(Substitute, key.cost);
      // 粗排给中心替换保留空间，精排仍使用完整似然罚分。
      s.channel.coarse_bonus += std::max(0., key.cost - 3.9);
      s.channel.touch = std::max(s.channel.touch, key.touch);
      s.channel.strong_touch |= key.strong;
      Advance(s, i + 1, &key.letter, 1);
    }
    State del = state;
    del.channel.Add(Delete, 4.6 - (repeat ? 1.3 : scrape ? .6 : 0.), repeat || scrape);
    del.channel.tail_repeat |= repeat && (i == n_ - 1 || (i == n_ - 2 && a == b));
    Push(del, i + 1);
    if (b && a != b) {
      State s = state;
      s.channel.Add(Transpose, 3.6, true);
      s.channel.last_edit = i + 1;
      const char swap[] = {b, a};
      Advance(s, i + 2, swap, 2);
    }
    if (i + 2 < n_ && state.channel.edits + 2 <= budget_) {
      const char c = code_[i + 2];
      State s = state;
      s.channel.Add(Transpose, 5.2, true);
      s.channel.last_edit = i + 2;
      ++s.channel.edits;
      const char left[] = {b, c, a}, right[] = {c, a, b};
      if (a != b && a != c) Advance(s, i + 3, left, 3);
      if (c != b && c != a) Advance(s, i + 3, right, 3);
    }
  }
};

struct Word {
  std::string text;
  double log_freq;
};
using Words = std::vector<Word>;

struct Sentence {
  double lex = -INFINITY;
  double gram = 0;
  std::string text;
  int words = 0;
  double weakest = INFINITY;
  const State* path = nullptr;
  double tail_gain = 0;
  double language() const { return lex + .45 * gram; }
  bool strong_word = false;
  double score() const {
    return language() + (strong_word ? std::max(-1.5, path->channel.score) : path->channel.score);
  }
};

struct Suggestion {
  std::string text;
  bool first;
};
using Suggestions = std::vector<Suggestion>;

// 返回首个 Unicode 标量的字节数。第二字节的范围排除过长编码、代理区和越界码点。
inline size_t Utf8Width(std::string_view text) {
  if (text.empty()) return 0;
  const auto lead = static_cast<unsigned char>(text[0]);
  if (lead < 0x80) return 1;
  if (lead < 0xc2 || lead > 0xf4) return 0;
  const size_t width = lead < 0xe0 ? 2 : lead < 0xf0 ? 3 : 4;
  if (text.size() < width) return 0;
  const auto second = static_cast<unsigned char>(text[1]);
  if ((lead == 0xe0 && second < 0xa0) || (lead == 0xed && second >= 0xa0) ||
      (lead == 0xf0 && second < 0x90) || (lead == 0xf4 && second >= 0x90))
    return 0;
  for (size_t i = 1; i < width; ++i)
    if ((text[i] & 0xc0) != 0x80) return 0;
  return width;
}

// 同一轮共享查词结果，含未命中。每个音节占十位，最高位的 1 保留前导零。
template <class Lookup, class Model>
class Decoder {
 public:
  Decoder(Lookup lookup, Model* model) : lookup_(lookup), model_(model) {}

  template <class Learned>
  Suggestions Decode(const Trie& trie, const std::string& code,
                     const std::vector<TapInfo>& taps, const Evidence& raw,
                     Learned learned) {
    cache_.reserve(code.size() * 40);
    gram_.reserve(code.size() * 8);
    auto paths = Lattice(trie, code, taps, raw.reading).Search([&](const State& s) {
      if (cache_.size() >= 320) return 0.f;
      const auto& words = Find(s, s.count - 2, s.count);
      return words.empty() ? 0.f :
          float(std::clamp((words[0].log_freq - 8.) * .32, 0., 1.6));
    });
    std::vector<const State*> candidates;
    candidates.reserve(paths.size());
    Sentence base;
    // 单音节按字频保护，多音节按整词频保护。
    const double frequent_limit = std::log(raw.single ? 1000000. : 10000.) - kLogScale;
    bool frequent = false;
    // 零编辑单独占位，先查完所有原码切分，再给编辑路径分配预算。
    for (auto& path : paths) {
      if (!path.channel.edits) {
        for (auto& s : Segment(path)) {
          if (!ScoreGram(s)) continue;
          frequent |= s.words == 1 && s.lex >= frequent_limit;
          if (s.language() > base.language()) base = std::move(s);
        }
      }
    }
    const bool broken = raw.reading == Reading::Broken;
    const bool protect_raw = frequent || raw.english || raw.english_prefix ||
                             (!base.path && raw.full()) || raw.repeated || raw.learned ||
                             raw.reading == Reading::PrefixOnly;
    if (paths.empty()) return {};
    const double baseline = base.path ? base.language() : Fallback(trie, code);
    for (auto& path : paths) {
      auto& ch = path.channel;
      if (!ch.edits) continue;
      // 强方向证据也用于精排，避免插入音节的高频词盖过实际偏触的邻键。
      if (raw.full() && !raw.single && !frequent && path.count <= 3 && ch.edits == 1 && ch.strong_touch)
        ch.score += 1.6 * ch.touch;
      if (raw.single && (ch.kinds != Substitute || !ch.touch)) continue;
      // 粗排只比较最优分词的词频，不构造同音文本。
      std::array<double, kMaxLength + 4> scores;
      scores[0] = 0;
      for (int end = 1; end <= path.count; ++end) {
        scores[end] = -INFINITY;
        for (int start = std::max(0, end - kMaxWord); start < end; ++start) {
          if (!std::isfinite(scores[start])) continue;
          const auto& words = Find(path, start, end);
          if (!words.empty())
            scores[end] = std::max(scores[end], scores[start] + std::max(0., words[0].log_freq) -
                                   kLogScale - (start ? kBoundaryCost : 0.));
        }
      }
      if (!std::isfinite(scores[path.count])) continue;
      path.rank = float(scores[path.count] + ch.score);
      candidates.push_back(&path);
    }
    std::stable_sort(candidates.begin(), candidates.end(), [](const State* a, const State* b) {
      return a->rank > b->rank;
    });
    std::vector<Sentence> finals;
    const int kRefine = code.size() > 12 ? 11 : 16;
    finals.reserve(3 * kRefine);
    int refined = 0;
    for (const auto* path : candidates) {
      if (refined >= kRefine) break;
      if (std::any_of(finals.begin(), finals.end(), [&](const Sentence& old) {
        return old.path->Same(*path);
      })) continue;
      ++refined;
      // 在同一条音节路径上重排词界和同音字。整词与拆词使用相同的逐字上下文。
      auto& texts = Segment(*path);
      if (refined <= 4) learned(*path, texts);
      for (auto& s : texts) {
        if (!ScoreGram(s)) continue;
        const auto& ch = path->channel;
        // 原码只能拼合时，强整词证据可抵消一部分中心触点罚分。
        s.strong_word = !protect_raw && !raw.single && ch.edits == 1 && ch.kinds == Substitute &&
            s.words == 1 && s.weakest >= std::log(300000.) &&
            (ch.touch || std::abs(taps[ch.last_edit].off_x) <= .31f) &&
            (broken ? code.size() >= 4 && s.gram >= 8. && s.language() - baseline >= 10.
                    : code.size() >= 5 && ch.score >= -6.5 && s.language() - baseline >= 5. &&
                      s.gram >= (ch.last_edit < int(code.size()) - 2 ? 4. : 9.));
        if (s.text != base.text) finals.push_back(std::move(s));
      }
    }
    if (finals.empty()) return {};
    std::sort(finals.begin(), finals.end(), [](const Sentence& a, const Sentence& b) {
      if (a.score() != b.score()) return a.score() > b.score();
      return a.text < b.text;
    });
    const auto& best = finals.front();
    const auto& channel = best.path->channel;
    double gap = INFINITY;
    for (const auto& alt : finals) {
      if (alt.text != best.text) {
        gap = best.score() - alt.score();
        break;
      }
    }
    const double gain = best.score() - baseline;
    const double language = best.language() - baseline;
    const bool one = channel.edits == 1;
    const bool interior = channel.last_edit < int(code.size()) - 2;
    // 简拼可能和断码重合，只接受证据充分的局部编辑，不自动补全声母。
    const bool local = (channel.kinds == Transpose && channel.edits <= 2) ||
                       (one && channel.structured && channel.kinds == Delete);
    const bool embedded = raw.abbreviation == Abbreviation::Embedded && code.size() >= 5 &&
        gain >= 5. && best.gram >= 4. && ((local && gap >= 1.5) ||
        (one && channel.kinds == Substitute && best.weakest >= std::log(40000.) && gap >= 1.8));
    const bool repair = broken && (embedded || (best.strong_word && interior && gap >= 1.8));
    const bool simple = one || local;
    const bool stable_tail = broken && (local || (one && channel.kinds == Insert))
        ? best.tail_gain >= 4. && gap >= 1.5 : best.tail_gain >= 6. && gap >= 2.;
    const bool protected_code = protect_raw || exhausted_ ||
        (raw.abbreviation != Abbreviation::None && !repair) ||
        channel.last_edit == int(code.size()) || channel.tail_repeat ||
        (raw.reading == Reading::FullExtendable && !raw.single && !interior &&
         !best.strong_word && !(local && gain >= 5.)) ||
        (best.path->extendable && best.words > 1 && !stable_tail);
    const double extra = .6 * (channel.edits - 1) + (best.gram > 0 ? 0. : 1.);
    bool strong = false;
    if (!protected_code && best.weakest >= std::log(1000.)) {
      if (raw.single) {
        strong = model_ && one && channel.strong_touch && channel.touch >= 1. &&
                 best.path->count == 1 && best.weakest >= std::log(1000000.) &&
                 language >= 1. && gap >= 1.5;
      } else if (broken) {
        strong = gain >= 2. + extra && gap >= (simple ? 1.2 : 2.) &&
                 (simple || int(code.size()) >= 4 * channel.edits) &&
                 (code.size() >= 5 || best.gram >= 6. || channel.touch > 0);
      } else if (one && interior && channel.kinds == Insert && gap >= 2. &&
                 best.gram >= 8. && language >= 6. && gain >= 2.) {
        strong = true;
      } else if (one && best.words == 1 && best.weakest >= std::log(10000.) &&
                 gap >= 1.2 && language >= 4. &&
                 (best.strong_word || channel.strong_touch ||
                  (language >= 7. && (channel.structured || (channel.kinds == Substitute && code.size() >= 5))))) {
        strong = gain >= .5;
      } else if (one && interior && channel.kinds == Substitute && best.words > 1 &&
                 best.gram >= 6. * (best.path->count - 1) && language >= 6. && gap >= 2.5) {
        strong = gain >= -.5;
      } else if (channel.strong_touch || (one && channel.touch >= .75)) {
        strong = gain >= 3.5 + extra && gap >= 1.5 && language >= 3.;
      } else if (channel.structured) {
        strong = gain >= 5. + extra && gap >= 2.;
      }
    }
    Suggestions out;
    if (strong) out.push_back({best.text, true});
    double score = -INFINITY;
    const Sentence* second = nullptr;
    for (const auto& s : finals) {
      const auto& ch = s.path->channel;
      if (strong && (s.text == best.text || s.path->Same(*best.path) ||
                     best.score() - s.score() > 2.5 || ch.edits > channel.edits)) continue;
      double delta = s.score() - baseline, language = s.language() - baseline;
      if (raw.single) {
        if (ch.edits != 1 || !ch.touch || delta < -3.2 || language < .5) continue;
      } else if (raw.full()) {
        if (frequent && !ch.touch) continue;
        if (ch.kinds == Substitute) {
          if (delta < -3.2 || language < 3. ||
              (!ch.touch && (ch.edits > 1 || (s.path->count >= 3 && delta < -.5)))) continue;
        } else if (delta < -1.5 || (!ch.structured && language < 3.) ||
                   (!ch.touch && !ch.tail_repeat && delta < 0.)) {
          continue;
        }
      } else if (delta < (raw.reading == Reading::PrefixOnly ? -1. : -1.5)) {
        continue;
      }
      if (s.weakest < std::log(1000.)) continue;
      double rank = delta + 1.25 * ch.touch;
      if (rank > score) {
        score = rank;
        second = &s;
      }
    }
    if (second) out.push_back({second->text, false});
    return out;
  }

 private:
  Lookup lookup_;
  Code ids_;
  Model* model_;
  std::unordered_map<uint64_t, Words> cache_;
  std::unordered_map<std::string, double> gram_;
  bool exhausted_ = false;

  // 无完整切分时保留缺口两侧的原码。每一侧取音节数最少的切分重算词界，
  // 未知片段按长度扣分，跨越缺口时不延续语法上下文。
  double Fallback(const Trie& trie, const std::string& code) {
    int n = int(code.size());
    std::array<State, kMaxLength + 1> left{}, right{};
    for (int i = 0; i < n; ++i) {
      if (i && !left[i].count) continue;
      int node = 0;
      for (int j = i; j < n; ++j) {
        node = trie.nodes[node].next[code[j] - 'a'];
        if (!node) break;
        int id = trie.nodes[node].id;
        auto& dst = left[j + 1];
        if (id < 0 || (dst.count && dst.count <= left[i].count + 1)) continue;
        dst = left[i];
        dst.ids[dst.count++] = uint16_t(id);
      }
    }
    for (int i = n - 1; i >= 0; --i) {
      int node = 0;
      for (int j = i; j < n; ++j) {
        node = trie.nodes[node].next[code[j] - 'a'];
        if (!node) break;
        int id = trie.nodes[node].id;
        auto& tail = right[j + 1];
        if (id < 0 || (j + 1 < n && !tail.count) ||
            (right[i].count && right[i].count <= tail.count + 1)) continue;
        right[i].ids[0] = uint16_t(id);
        std::copy_n(tail.ids.begin(), tail.count, right[i].ids.begin() + 1);
        right[i].count = tail.count + 1;
      }
    }
    auto score = [&](const State& path) {
      if (!path.count) return 0.;
      auto& words = Segment(path);
      if (words.empty()) return -kLogScale * path.count;
      if (!ScoreGram(words[0])) return words[0].lex;
      return words[0].language();
    };
    int begin = 0, end = n;
    for (int i = 0; i < n; ++i) {
      if (i && !left[i].count) continue;
      for (int j = i + 1; j - i < end - begin && j <= n; ++j) {
        if (j < n && !right[j].count) continue;
        begin = i;
        end = j;
        break;
      }
    }
    return std::max(-8. - 1.4 * n, score(left[begin]) + score(right[end]) - 8. -
                                      1.4 * (end - begin));
  }

  const Words& Find(const State& path, int start, int end) {
    uint64_t key = 1;
    for (int i = start; i < end; ++i) key = (key << 10) | path.ids[i];
    auto it = cache_.find(key);
    if (it != cache_.end()) return it->second;
    if (cache_.size() >= kMaxLookups) {
      exhausted_ = true;
      static const Words empty;
      return empty;
    }
    ids_.assign(path.ids.begin() + start, path.ids.begin() + end);
    return cache_.emplace(key, lookup_(ids_)).first->second;
  }

  std::array<std::vector<Sentence>, kMaxLength + 4> beam_;
  std::vector<Sentence>& Segment(const State& path) {
    auto& beam = beam_;
    if (beam[0].empty()) beam[0].emplace_back().lex = 0;
    for (int end = 1; end <= path.count; ++end) {
      auto& bucket = beam[end];
      bucket.clear();
      for (int start = std::max(0, end - kMaxWord); start < end; ++start) {
        if (beam[start].empty()) continue;
        const auto& words = Find(path, start, end);
        for (const auto& w : words) {
          for (const auto& prev : beam[start]) {
            double lex = prev.lex + std::max(0., w.log_freq) - kLogScale -
                         (start ? kBoundaryCost : 0.);
            bucket.push_back({lex, 0, prev.text + w.text, prev.words + 1,
                              std::min(prev.weakest, w.log_freq), &path});
          }
        }
      }
      std::sort(bucket.begin(), bucket.end(), [](const Sentence& a, const Sentence& b) {
        return a.lex > b.lex;
      });
      // 去掉不同分词拼出的同一文本，给同音词留名额。
      int kept = 0;
      for (auto& s : bucket) {
        int j = 0;
        while (j < kept && bucket[j].text != s.text) ++j;
        if (j != kept) continue;
        if (&s != &bucket[kept]) bucket[kept] = std::move(s);
        if (++kept == 3) break;
      }
      bucket.resize(kept);
    }
    return beam[path.count];
  }

  bool ScoreGram(Sentence& s) {
    // 先验完整句，避免坏尾字之前的合法前缀触发 Octagram 查询。
    std::string_view text(s.text);
    while (!text.empty()) {
      const size_t width = Utf8Width(text);
      if (!width) return false;
      text.remove_prefix(width);
    }
    if (!model_) return true;
    std::string history;
    int length = 0;
    text = s.text;
    while (!text.empty()) {
      const size_t width = Utf8Width(text);
      std::string c(text.substr(0, width));
      text.remove_prefix(width);
      if (length) {
        auto key = history + c;
        auto it = gram_.find(key);
        if (it == gram_.end()) {
          if (gram_.size() + 2 > kMaxGram) {
            exhausted_ = true;
            return false;
          }
          auto [floor, added] = gram_.emplace(c, 0.);
          if (added) floor->second = model_->Query("", c, false);
          double gain = model_->Query(history, c, false) - floor->second;
          it = gram_.emplace(std::move(key), std::clamp(gain, 0., 10.)).first;
        }
        s.tail_gain = it->second;
        s.gram += s.tail_gain;
      }
      if (length == 4) {
        history.erase(0, Utf8Width(history));
      } else {
        ++length;
      }
      history += c;
    }
    return true;
  }
};

}  // namespace rime::ice
