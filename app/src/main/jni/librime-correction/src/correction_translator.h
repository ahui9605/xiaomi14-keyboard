// 雾凇使用全拼联合解码，其他方案保留原邻键信道。
#ifndef RIME_CORRECTION_TRANSLATOR_H_
#define RIME_CORRECTION_TRANSLATOR_H_

#include <array>
#include <mutex>
#include <string>
#include <vector>

#include <rime/gear/translator_commons.h>
#include <rime/translation.h>
#include <rime/translator.h>
#include <rime/dict/dictionary.h>
#include <rime/dict/user_dictionary.h>

namespace rime {

class Grammar;
namespace ice { class Trie; }

// 一次字母按键的几何信息（Kotlin 侧 KeyButton 采集）。
// P2：每键可携带空间候选（按下键 + 邻键），native 侧据此混合打分，
//     兼容旧路径——candidates 为空时回退静态邻键表。
struct TapInfo {
  char letter;      // 按下的字母（小写）
  float off_x;      // (触点x - 按下键心x) / 键宽
  float off_y;      // (触点y - 按下键心y) / 键高
  bool has_offset;  // 是否有真实触点坐标
  struct Candidate {
    char letter;    // 候选字母（小写）
    float score;    // 空间概率（0~1，softmax 归一）
  };
  std::vector<Candidate> candidates;  // 可空 = 无空间信息
};

// 插件配置（schema 的 correction/ 命名空间）
struct CorrectionConfig {
  bool enable = false;
  std::string mode = "append";   // append：只追加纠错候选（v1）
  float lambda = 1.0f;           // 语言项权重
  float margin = 2.0f;           // 触发所需最小增益（nats）
  int max_candidates = 3;        // 最多给出几个纠错候选
  // 偏移幅度下限（键尺寸单位，Kotlin 侧已做每键校准，作用于校准后残差）。
  // 0.3 ≈ 校准后干净击键残差（中位 ~0.16）的 2σ；0 = 关闭该门。
  float min_off = 0.3f;
  int min_code_length = 2;
  // 跨行方向先验（nats）：diff 位替换跨行时 gain 加此项。
  // 依据：TSI 真实误触 81% 同行 / 19% 跨行，而信道对纵向偏移的响应更陡
  // （TSI 归一化 y 噪声 0.164 < x 0.226），纵向候选被系统性高估——真机重放
  // 实测误纠候选 58% 是跨行。-0.7 使跨行误报约减半，跨行真错误召回仅
  // -1.7pp（TSI 噪声仿真 8000 样本）。0 = 关闭。
  float cross_row_penalty = -0.7f;
  // 前缀态几何门：原码是合法前缀且无完整词条时（用户大概率还要继续打字），
  // 要求候选的几何增益 > 0 才允许触发。前缀基线是常数 -6，任何邻码词都能靠
  // 词频压过它——真机实测 54% 的候选是这种「打对了还推生僻词」的噪音；
  // 按对时信道强烈支持原字母（geo 增益深负），按偏时有真实偏移信号（正）。
  bool prefix_geo_gate = true;
  // P2：混合打分权重。spatial_weight > 0 且 tap 携带候选时，
  // score = channel_weight * log(p_channel) + spatial_weight * log(p_spatial) + lambda * lang。
  // 默认 0 = 不叠加空间分（与旧版行为完全一致）。
  float spatial_weight = 0.0f;
  float channel_weight = 1.0f;
};

// ---- 侧信道：Kotlin → 插件（线程安全，单例） ----
class CorrectionPriors {
 public:
  static CorrectionPriors& Instance();

  void SetEnabled(bool enabled) { enabled_ = enabled; }
  bool enabled() const { return enabled_; }

  // 与 Rime 当前组合编码对齐的按键序列（右对齐截断到最近 max_taps 个）
  void SetTaps(const std::vector<TapInfo>& taps);
  // P2：携带空间候选的版本（TapInfo::candidates 非空时生效）
  void SetTapsEx(const std::vector<TapInfo>& taps);
  void Clear();

  // 信道模型路径（语言分与出词均来自 schema 自己的词典，见 dict_）
  void SetModelPaths(const std::string& channel_path);
  bool LoadModels();

  // 取与给定编码长度匹配的 tap 序列；不匹配返回 false（宁可不用先验，不用错位的）
  bool TapsFor(const std::string& code, std::vector<TapInfo>* out) const;

  // 记录最近一次整串查询产生的二级纠错候选，避免短音节同音字过多时被 50 候选分页截断。
  void SetTier2(const std::string& code, std::vector<std::string> texts);
  void ClearTier2();
  void AllowMemory(const std::string& code);
  bool AllowsMemory(const std::string& code) const;
  std::vector<std::string> Tier2For(const std::string& code) const;

  static constexpr size_t kMaxTaps = 48;

 private:
  mutable std::mutex mutex_;
  bool enabled_ = false;
  std::vector<TapInfo> taps_;
  std::string memory_code_;
  std::string last_tier2_code_;
  std::vector<std::string> last_tier2_texts_;
  std::string channel_path_;
  bool models_requested_ = false;
};

// schema 补丁（Kotlin 侧经 JNI 使用；与 T9 插件的 GetT9SchemaPatches 同款）
std::vector<std::string> GetCorrectionSchemaPatches();

class CorrectionTranslator : public Translator, public TranslatorOptions {
 public:
  explicit CorrectionTranslator(const Ticket& ticket);
  ~CorrectionTranslator() override;

  an<Translation> Query(const string& input, const Segment& segment) override;

 private:
  CorrectionConfig config_;
  // 与 table_translator 用同一套组件加载同一份词典 / 用户词典（配置里指定 dictionary:）
  the<Dictionary> dict_;  the<UserDictionary> user_dict_;
  the<Dictionary> english_;
  the<UserDictionary> mixed_;
  the<Grammar> grammar_;
  the<ice::Trie> ice_trie_;
};

class CorrectionTranslatorComponent : public CorrectionTranslator::Component {
 public:
  CorrectionTranslatorComponent() = default;
  CorrectionTranslator* Create(const Ticket& ticket) override;
};

}  // namespace rime

// ---- JNI 侧信道接口（供 librime_jni 调用） ----
extern "C" {
// 设置几何先验：letters/off_x/off_y 等长；off 可为 NaN（无真实坐标）
void correction_set_taps(const char* letters, const float* off_x,
                         const float* off_y, int n);
// P2：携带空间候选的先验（cand_* 为 n*kMaxSpatialCand 的扁平数组，
//  每键最多 kMaxSpatialCand 个候选，cand_counts[i] 为该键实际数量）
void correction_set_taps_ex(const char* letters, const float* off_x,
                            const float* off_y, const char* cand_letters,
                            const float* cand_scores, const int* cand_counts,
                            int n, int max_cand);
// 设置 26 键真实几何（各 52 个 float：x/y 或 w/h）
void correction_set_key_geometry(const float* centers_xy,
                                 const float* sizes_wh, int n);
void correction_set_enabled(int enabled);
void correction_clear_taps();
void correction_set_model_paths(const char* channel_path, const char* code_table_path);
// 插件日志文件路径（Kotlin 侧送入；不依赖 logcat，见 correction_translator.cc）
void correction_set_log_file(const char* path);
}

#endif  // RIME_CORRECTION_TRANSLATOR_H_
