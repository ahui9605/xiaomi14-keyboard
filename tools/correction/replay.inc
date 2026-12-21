// 固定种子，独立双轴高斯，截断到 ±0.45。用原始 mt19937 输出避免标准库分布差异。
struct Scatter {
  mt19937 rng{532};
  double uniform() { return (double(rng()) + .5) / 4294967296.; }
  vector<TapInfo> taps(const string& code, bool random) {
    vector<TapInfo> out;
    for (char c : code) {
      double r = random ? .2 * sqrt(-2 * log(uniform())) : 0;
      double angle = random ? 6.283185307179586 * uniform() : 0;
      out.push_back({c, float(clamp(r * cos(angle), -.45, .45)),
                         float(clamp(r * sin(angle), -.45, .45)), true});
    }
    return out;
  }
};

template <class Query>
void ReplayShort(Query query, const vector<string>& codes, const string& group) {
  Scatter scatter;
  int changed = 0, prefixes = 0, wrong = 0;
  set<string> seen;
  for (const string& code : codes) {
    assert(!code.empty() && code.size() <= 7);
    for (int trial = 0; trial < 20; ++trial) {
      auto taps = scatter.taps(code, true);
      for (size_t n = code.size(); n > 0; --n) {
        taps.resize(n);
        auto hit = query(code.substr(0, n), taps);
        if (n == code.size()) {
          if (!hit.first.empty()) ++changed;
        } else {
          ++prefixes;
          if (!hit.first.empty()) {
            if (seen.insert(code.substr(0, n)).second) cout << "bad " << code.substr(0, n) << " => " << hit.first << endl;
            ++wrong;
          }
        }
      }
    }
  }
  cout << group << " first=" << changed << "/" << codes.size() * 20
       << " prefixes=" << wrong << "/" << prefixes << endl;
  assert(!changed && wrong * 100 < prefixes);
}

// 按完整句子的可行切分独立标出音节中间的位置，包含前缀也可独立成音的歧义点。
template <class Query>
void ReplayUnfinished(Query query, const vector<Syllable>& syllables) {
  set<string> vocab;
  for (const auto& s : syllables) vocab.insert(s.spelling);
  ifstream input("tools/correction/common.tsv");
  Scatter scatter;
  int rows = 0, partial = 0, ambiguous = 0, changed = 0;
  string code, expected;
  while (input >> code >> expected) {
    ++rows;
    size_t n = code.size();
    vector<bool> head(n + 1), tail(n + 1), inside(n);
    head[0] = tail[n] = true;
    for (size_t i = 0; i < n; ++i)
      for (size_t j = i + 1; head[i] && j <= min(n, i + 6); ++j)
        if (vocab.count(code.substr(i, j - i))) head[j] = true;
    assert(head[n]);
    for (size_t i = n; i-- > 0;) {
      for (size_t j = i + 1; j <= min(n, i + 6); ++j) {
        if (!tail[j] || !vocab.count(code.substr(i, j - i))) continue;
        tail[i] = true;
        if (head[i]) fill(inside.begin() + i + 1, inside.begin() + j, true);
      }
    }
    for (size_t i = 1; i < n; ++i) {
      if (!inside[i]) continue;
      string prefix = code.substr(0, i);
      if (head[i]) ++ambiguous;
      else ++partial;
      for (int trial = 0; trial < 5; ++trial) {
        auto hit = query(prefix, scatter.taps(prefix, true));
        if (!hit.first.empty() && ++changed <= 10)
          cout << "unfinished " << prefix << " full=" << head[i] << " => " << hit.first << endl;
      }
    }
  }
  cout << "unfinished " << partial << " ambiguous " << ambiguous << " first="
       << changed << "/" << 5 * (partial + ambiguous) << endl;
  assert(rows == 300 && 5 * (partial + ambiguous) == 14770 && !changed);
}

template <class Query>
void Replay(Query query, unsigned seed) {
  Scatter scatter;
  scatter.rng.seed(seed);
  cout << "scatter seed=" << seed << endl;
  auto rows = [](string name) {
    ifstream input("tools/correction/" + name + ".tsv");
    assert(input);
    vector<pair<string,string>> values;
    string code, expected;
    while (input >> code >> expected) {
      string rest;
      getline(input, rest);
      values.emplace_back(code, expected);
    }
    return values;
  };
  auto good = rows("common");
  auto original = rows("sentences");
  auto extra = rows("extra_typos");
  assert(good.size() == 300 && original.size() == 10 && extra.size() == 7);
  int changed = 0, second = 0;
  for (const auto& [code, expected] : good) {
    for (int trial = 0; trial < 20; ++trial) {
      auto hit = query(code, scatter.taps(code, true));
      if (!hit.second.empty()) ++second;
      if (!hit.first.empty()) {
        if (changed < 8) cout << "override " << code << " " << expected << " => " << hit.first << endl;
        ++changed;  // 保守计数，任何抢首都算，包括同字
      }
    }
  }
  cout << "scatter common first=" << changed << "/6000 second=" << second << endl;
  vector<pair<string,string>> errors;
  for (size_t i = 0; i < original.size(); ++i) {
    const auto& [code, expected] = original[i];
    auto hit = query(code, scatter.taps(code, false));
    cout << "center row " << i+1 << " first=" << hit.first << " second=" << hit.second << endl;
    if (i < 2 || i >= 7) errors.push_back(original[i]);
  }
  errors.insert(errors.end(), extra.begin(), extra.end());
  assert(errors.size() == 12);
  int top = 0, suggestions = 0, wrong = 0;
  for (const auto& [code, expected] : errors) {
    int correct = 0, suggested = 0, misses = 0;
    for (int trial = 0; trial < 20; ++trial) {
      auto hit = query(code, scatter.taps(code, true));
      auto correct_text = [&](const string& text) {
        return text == expected ||
            (expected == "测试进行以下测试" && text == "测试进行一下测试");
      };
      if (!hit.first.empty()) {
        if (correct_text(hit.first)) ++correct;
        else {
          if (misses < 3) cout << "wrong " << code << " => " << hit.first << endl;
          ++misses;
        }
      }
      if (correct_text(hit.second)) ++suggested;
    }
    cout << "scatter " << code << " first=" << correct << "/20 second=" << suggested
         << " wrong=" << misses << endl;
    top += correct;
    wrong += misses;
    suggestions += suggested;
  }
  cout << "scatter errors first=" << top << "/240 second=" << suggestions
       << " wrong=" << wrong << endl;
  assert(!changed && second < 300);
}
