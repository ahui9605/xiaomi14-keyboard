// 编译生产 Query 的雾凇分支，只模拟引擎、词典存取和候选容器。
namespace offline {
template<class T> using an = shared_ptr<T>;
template<class T, class... A> an<T> New(A&&... args) {
  return make_shared<T>(std::forward<A>(args)...);
}
struct Segment {
  size_t start, end;
  bool HasAnyTagIn(int) const { return true; }
};
struct SimpleCandidate {
  string type, text, comment, preedit;
  double quality = 0;
  SimpleCandidate(string t, size_t start, size_t end, string value,
                  string note, string raw)
      : type(t), text(value), comment(note), preedit(raw) {
    assert(start == 0 && end == raw.size());
  }
  void set_quality(double q) { quality = q; }
};
struct Translation {
  vector<an<SimpleCandidate>> candidates;
  void Append(an<SimpleCandidate> c) { candidates.push_back(c); }
  size_t size() const { return candidates.size(); }
};
using FifoTranslation = Translation;
struct CorrectionPriors {
  vector<TapInfo> taps;
  static CorrectionPriors& Instance() { static CorrectionPriors p; return p; }
  bool enabled() { return true; }
  bool TapsFor(const string& code, vector<TapInfo>* result) {
    if (code.size() != taps.size()) return false;
    for (size_t i = 0; i < code.size(); ++i)
      if (code[i] != taps[i].letter) return false;
    *result = taps;
    return true;
  }
  string memory_code;
  void ClearTier2() { memory_code.clear(); }
  void AllowMemory(const string& code) { memory_code = code; }
  void SetTier2(const string&, vector<string>) {}
};
struct Engine {
  Engine* schema() { return this; }
  string schema_id() { return "rime_ice"; }
};
struct Prism {
  struct Match { size_t length; };
  set<string> keys;
  bool HasKey(const string& s) const { return keys.count(s); }
  void CommonPrefixSearch(string_view s, vector<Match>* out) const {
    out->clear();
    for (size_t n = 1; n <= min(size_t(6), s.size()); ++n)
      if (HasKey(string(s.substr(0, n)))) out->push_back({n});
  }
  void ExpandSearch(string_view s, vector<Match>* out, size_t limit) const {
    assert(limit == 1);
    out->clear();
    auto it = keys.lower_bound(string(s));
    if (it != keys.end() && it->compare(0, s.size(), s) == 0) out->push_back({it->size()});
  }
};
struct Dictionary {
  Prism index;
  bool available = true;
  bool loaded() { return available; }
  string name() { return "rime_ice"; }
  Prism* prism() { return &index; }
};
struct SyllableGraph {
  size_t interpreted_length = 0;
  map<size_t, map<size_t, int>> edges;
};
struct Syllabifier {
  void BuildSyllableGraph(const string& code, const Prism&, SyllableGraph* graph) {
    graph->interpreted_length = code.size();
    graph->edges[0][code.size()] = 1;
  }
};
struct DictEntry {
  size_t remaining_code_length = 0;
  string text;
  int commit_count = 0;
  double weight = -10;
  bool IsExactMatch() const { return !remaining_code_length; }
};
struct UserDictEntryIterator {
  an<DictEntry> entry;
  bool exhausted() const { return !entry; }
  an<DictEntry> Peek() { return entry; }
  void Next() { entry.reset(); }
};
struct UserDictionary : Dictionary {
  string live, chosen;
  bool learned = false;
  size_t remaining = 0;
  using Matches = map<size_t, UserDictEntryIterator>;
  an<Matches> Lookup(const SyllableGraph& graph, int, int, int, double, size_t end) {
    assert(end == graph.interpreted_length);
    if (!learned) return {};
    auto matches = New<Matches>();
    (*matches)[end].entry = New<DictEntry>();
    (*matches)[end].entry->remaining_code_length = remaining;
    return matches;
  }
  void LookupWords(UserDictEntryIterator* entries, const string& code, bool predictive) {
    assert(!predictive);
    if (code == live || index.HasKey(code)) {
      entries->entry = New<DictEntry>();
      entries->entry->remaining_code_length = remaining;
      if (!chosen.empty()) {
        entries->entry->text = chosen;
        entries->entry->commit_count = 2;
        entries->entry->weight = -2;
      }
    }
  }
};
#include "user.inc"

void TestUser() {
  UserDictionary db;
  db.live = "duo wei";
  SyllableGraph graph;
  graph.edges[0][3] = graph.edges[3][6] = 1;
  graph.interpreted_length = 6;
  auto live = IceUserEntry(&db, graph, "duowei");
  assert(live && live->weight == -11);
  graph.edges[0][6] = 1;
  assert(IceUserEntry(&db, graph, "duowei"));
  db.live.clear();
  assert(!IceUserEntry(&db, graph, "duowei"));
  db.learned = true;
  assert(IceUserEntry(&db, graph, "duowei")->weight == -10);
  assert(!IceUserEntry(&db, graph, "duoweix"));
  db.remaining = 1;
  assert(!IceUserEntry(&db, graph, "duowei"));
  db.index.keys.insert("miniq");
  assert(!IceMixed(&db, "miniq"));
  db.remaining = 0;
  assert(!IceMixed(&db, "mi") && IceMixed(&db, "miniq"));
}

struct CorrectionTranslator {
  CorrectionConfig config_;
  Engine engine;
  Engine* engine_ = &engine;
  an<Dictionary> dict_ = New<Dictionary>(), english_ = New<Dictionary>();
  an<UserDictionary> mixed_ = New<UserDictionary>(), user_dict_ = New<UserDictionary>();
  an<Trie> ice_trie_ = New<Trie>();
  an<Octagram> grammar_ = New<Octagram>();
  unordered_map<uint64_t, Words> words;
  int calls = 0;
  int tags() { return 0; }
  int blacklist() { return 0; }
  bool IsUserDictDisabledFor(const string&) { return false; }
  int LetterIndex(char c) { return c >= 'a' && c <= 'z' ? c - 'a' : -1; }
  void EmitLog(const string&) {}
  Words IceWords(Dictionary*, const Code& ids, int) {
    ++calls;
    uint64_t key = 1;
    for (int id : ids) key = (key << 10) | id;
    auto it = words.find(key);
    return it == words.end() ? Words{} : it->second;
  }
  an<Translation> Query(const string&, const Segment&);
};
#include "query.inc"

struct Result {
  string first, second;
  int Position(const string& want) const {
    return first == want ? 1 : second == want ? 2 : 0;
  }
};
Result Run(CorrectionTranslator& tr, const string& code, const vector<TapInfo>& taps) {
  tr.calls = 0;
  CorrectionPriors::Instance().taps = taps;
  auto result = tr.Query(code, {0, code.size()});
  assert(tr.calls <= kMaxLookups);
  Result out;
  if (!result) return out;
  assert(result->size() > 0 && result->size() <= 2);
  for (const auto& c : result->candidates) {
    assert(c->preedit == code && !c->text.empty());
    if (c->quality == 4.) {
      assert(c->type == "sentence_correction" && c->comment == "xime:primary");
      assert(out.first.empty() && out.second.empty());
      out.first = c->text;
    } else {
      assert(c->quality == -1. && c->type == "tap_correction" && c->comment == "纠错");
      assert(out.second.empty() && out.first != c->text);
      out.second = c->text;
    }
  }
  return out;
}
}  // namespace offline
