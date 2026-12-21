// 从词频和日常句生成独立样本，不根据解码结果筛题。
struct Stats {
  int first = 0, second = 0, wrong = 0, max_lookups = 0;
  vector<double> times;
  void Add(const offline::Result& result, const string& want, double us, int calls) {
    first += result.first == want;
    second += result.second == want;
    wrong += !result.first.empty() && result.first != want;
    max_lookups = max(max_lookups, calls);
    times.push_back(us);
  }
  void Print(const string& group) {
    sort(times.begin(), times.end());
    double sum = 0;
    for (double value : times) sum += value;
    cout << group << " n=" << times.size() << " first=" << first << " second=" << second
         << " wrong_first=" << wrong << " mean_us=" << sum / times.size()
         << " p95_us=" << times[(times.size() * 95 - 1) / 100]
         << " max_lookups=" << max_lookups << endl;
  }
};

void Blind(offline::CorrectionTranslator& tr) {
  using Sample = pair<string, string>;
  vector<Sample> words, daily;
  for (const auto& [key, entries] : tr.words) {
    if (entries.empty() || entries.front().log_freq < log(100000.)) continue;
    string code;
    for (auto k = key; k > 1; k >>= 10)
      code = tr.ice_trie_->names.at(k & 1023) + code;
    if (code.size() >= 5 && code.size() <= 12)
      words.emplace_back(code, entries.front().text);
  }
  sort(words.begin(), words.end());
  ifstream input("tools/correction/common.tsv");
  string code, text;
  while (input >> code >> text) daily.emplace_back(code, text);
  assert(daily.size() == 300 && words.size() >= 500);

  Scatter noise;
  mt19937 rng(20261220);
  Stats total, from_words, from_daily;
  set<string> used;
  for (string kind : {"sub_center", "sub_edge", "sub_cross_row", "missing",
                      "repeat", "scrape", "swap", "move2", "two_sub",
                      "mixed", "three", "right+0.08"}) {
    Stats stats;
    for (const auto* pool : {&words, &daily}) {
      if (kind == "three" && pool == &words) continue;
      int wanted = kind == "three" ? 100 : 50;
      for (int tries = 0; wanted && tries < 10000; ++tries) {
        auto [clean, want] = pool->at(rng() % pool->size());
        string raw = clean;
        int n = int(raw.size());
        if (n < 5 || n > kMaxLength || (kind == "three" && n < 13)) continue;
        int pos = int(rng() % n);
        auto neighbor = [&](char key, bool cross) {
          auto keys = correction::NeighborTable::Instance().Neighbors(key - 'a');
          keys.erase(remove_if(keys.begin(), keys.end(), [&](int k) {
            return correction::SameRow(k, key - 'a') == cross;
          }), keys.end());
          return keys.empty() ? key : char('a' + keys[rng() % keys.size()]);
        };
        if (kind == "missing") {
          raw.erase(pos, 1);
        } else if (kind == "repeat" || kind == "scrape") {
          char extra = kind == "repeat" ? raw[pos] : neighbor(raw[pos], false);
          raw.insert(pos, 1, extra);
        } else if (kind == "swap") {
          if (pos + 1 == n || raw[pos] == raw[pos + 1]) continue;
          swap(raw[pos], raw[pos + 1]);
        } else if (kind == "move2") {
          if (pos + 2 >= n || raw[pos] == raw[pos + 1] || raw[pos] == raw[pos + 2]) continue;
          rotate(raw.begin() + pos, raw.begin() + pos + 1, raw.begin() + pos + 3);
        } else {
          raw[pos] = neighbor(clean[pos], kind == "sub_cross_row");
          if (raw[pos] == clean[pos]) continue;
          if (kind == "two_sub" || kind == "three" || kind == "mixed") {
            int j = (pos + n / 2) % n;
            if (kind == "mixed") {
              if (n < 6) continue;
              raw.erase(j, 1);
            } else {
              raw[j] = neighbor(clean[j], false);
              if (kind == "three") {
                int k = (pos + n / 4) % n;
                raw[k] = neighbor(clean[k], false);
              }
            }
          }
        }
        if (raw.size() > kMaxLength || !used.insert(raw).second) continue;
        --wanted;
        auto taps = noise.taps(raw, kind != "sub_center");
        if (kind == "sub_edge" || kind == "sub_cross_row" || kind == "right+0.08") {
          auto d = correction::KeyOffset(raw[pos] - 'a', clean[pos] - 'a');
          taps[pos].off_x = .45f * d.x;
          taps[pos].off_y = .45f * d.y;
        }
        if (kind == "right+0.08")
          for (auto& tap : taps) tap.off_x = clamp(tap.off_x + .08f, -.5f, .5f);
        auto start = chrono::steady_clock::now();
        auto result = offline::Run(tr, raw, taps);
        double us = chrono::duration<double, micro>(chrono::steady_clock::now() - start).count();
        (pool == &daily ? from_daily : from_words).Add(result, want, us, tr.calls);
        stats.Add(result, want, us, tr.calls);
        total.Add(result, want, us, tr.calls);
      }
      assert(!wanted);
    }
    stats.Print(kind);
  }
  assert(used.size() == 1200);
  from_words.Print("words");
  from_daily.Print("daily");
  total.Print("blind");
}
