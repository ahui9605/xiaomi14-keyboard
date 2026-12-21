// 邻键误触纠错 JNI：
//   1) 几何先验侧信道：Kotlin 把最近按键的 (字母, off_x, off_y) 送入插件
//   2) schema 补丁注入：把 correction_translator 注入目标方案（照 T9 的 custom.yaml 思路）
//   3) 信道模型加载：从 assets 解出的 channel.onnx 路径初始化
#include <jni.h>

#include <android/log.h>

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "correction_translator.h"

#define LOG_TAG "CorrectionJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

bool ReadFile(const std::string& path, std::string* out) {
  FILE* f = fopen(path.c_str(), "rb");
  if (!f)
    return false;
  fseek(f, 0, SEEK_END);
  long n = ftell(f);
  fseek(f, 0, SEEK_SET);
  if (n < 0) {
    fclose(f);
    return false;
  }
  out->resize(static_cast<size_t>(n));
  size_t got = fread(&(*out)[0], 1, static_cast<size_t>(n), f);
  fclose(f);
  out->resize(got);
  return true;
}

bool WriteFile(const std::string& path, const std::string& content) {
  FILE* f = fopen(path.c_str(), "wb");
  if (!f)
    return false;
  fwrite(content.c_str(), 1, content.size(), f);
  fclose(f);
  return true;
}

// 从 schema 文本提取主 translator 的词典名（translator: 段下的 dictionary: 键）。
// 纠错插件复用该词典做语言打分与出词——语言侧永远用当前方案自己的词典，
// 五笔出五笔词、拼音出拼音词，绝不跨码制（空/解析失败返回空串，注入方跳过）。
std::string PrimaryDictionaryOf(const std::string& schema_content) {
  std::istringstream in(schema_content);
  std::string line;
  size_t translator_indent = std::string::npos;
  while (std::getline(in, line)) {
    // 方案文件可能是 CRLF（如雾凇 rime_ice.schema.yaml），比对段名前去掉行尾回车和空白
    const size_t last = line.find_last_not_of(" \t\r");
    line.resize(last == std::string::npos ? 0 : last + 1);
    const size_t indent = line.find_first_not_of(" \t");
    if (indent == std::string::npos || line[indent] == '#')
      continue;
    const size_t end = line.size();
    if (line.compare(indent, end - indent, "translator:") == 0) {
      translator_indent = indent;
      continue;
    }
    if (translator_indent != std::string::npos) {
      if (indent <= translator_indent)
        break;  // 离开 translator: 段
      const std::string key = "dictionary:";
      const size_t pos = line.find(key);
      if (pos != std::string::npos) {
        std::string value = line.substr(pos + key.size());
        // 去空白与行内注释
        const size_t hash = value.find('#');
        if (hash != std::string::npos) value.resize(hash);
        value.erase(0, value.find_first_not_of(" \t"));
        value.erase(value.find_last_not_of(" \t\r\"'") + 1);
        if (!value.empty()) return value;
      }
    }
  }
  return "";
}

}  // namespace

extern "C" {

// 插件日志文件（插件内部直接写文件，不依赖 logcat / JNI 回调）
JNIEXPORT void JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeSetLogFile(JNIEnv* env, jclass,
                                                                      jstring j_path) {
  const char* p = j_path ? env->GetStringUTFChars(j_path, nullptr) : nullptr;
  correction_set_log_file(p);
  LOGI("plugin log file: %s", p ? p : "(null)");
  if (p) env->ReleaseStringUTFChars(j_path, p);
}

// ---- 1) 几何先验侧信道 ----
// P2: 携带空间候选的增强版（cand_letters/cand_scores 为 n*max_cand 扁平数组）
JNIEXPORT void JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeSetTapsEx(
    JNIEnv* env, jclass, jbyteArray letters, jfloatArray off_x, jfloatArray off_y,
    jbyteArray cand_letters, jfloatArray cand_scores, jintArray cand_counts,
    jint max_cand) {
  if (!letters || !off_x || !off_y || !cand_letters || !cand_scores ||
      !cand_counts || max_cand <= 0) {
    // 回退旧路径
    correction_set_taps(nullptr, nullptr, nullptr, 0);
    return;
  }
  const jsize n = env->GetArrayLength(letters);
  if (n <= 0 || env->GetArrayLength(off_x) != n || env->GetArrayLength(off_y) != n) {
    correction_clear_taps();
    return;
  }
  jbyte* l = env->GetByteArrayElements(letters, nullptr);
  jfloat* ox = env->GetFloatArrayElements(off_x, nullptr);
  jfloat* oy = env->GetFloatArrayElements(off_y, nullptr);
  jbyte* cl = env->GetByteArrayElements(cand_letters, nullptr);
  jfloat* cs = env->GetFloatArrayElements(cand_scores, nullptr);
  jint* cc = env->GetIntArrayElements(cand_counts, nullptr);

  correction_set_taps_ex(
      reinterpret_cast<const char*>(l), ox, oy,
      reinterpret_cast<const char*>(cl), cs, cc,
      n, max_cand);

  env->ReleaseByteArrayElements(letters, l, JNI_ABORT);
  env->ReleaseFloatArrayElements(off_x, ox, JNI_ABORT);
  env->ReleaseFloatArrayElements(off_y, oy, JNI_ABORT);
  env->ReleaseByteArrayElements(cand_letters, cl, JNI_ABORT);
  env->ReleaseFloatArrayElements(cand_scores, cs, JNI_ABORT);
  env->ReleaseIntArrayElements(cand_counts, cc, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeSetTaps(
    JNIEnv* env, jclass, jbyteArray letters, jfloatArray off_x, jfloatArray off_y) {
  if (!letters || !off_x || !off_y) {
    correction_clear_taps();
    return;
  }
  const jsize n = env->GetArrayLength(letters);
  if (n <= 0 || env->GetArrayLength(off_x) != n || env->GetArrayLength(off_y) != n) {
    correction_clear_taps();
    return;
  }
  jbyte* l = env->GetByteArrayElements(letters, nullptr);
  jfloat* ox = env->GetFloatArrayElements(off_x, nullptr);
  jfloat* oy = env->GetFloatArrayElements(off_y, nullptr);
  std::vector<char> ls(static_cast<size_t>(n));
  for (jsize i = 0; i < n; ++i)
    ls[i] = static_cast<char>(l[i]);
  correction_set_taps(ls.data(), ox, oy, n);
  env->ReleaseByteArrayElements(letters, l, JNI_ABORT);
  env->ReleaseFloatArrayElements(off_x, ox, JNI_ABORT);
  env->ReleaseFloatArrayElements(off_y, oy, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeSetKeyGeometry(
    JNIEnv* env, jclass, jfloatArray centers_xy, jfloatArray sizes_wh) {
  if (!centers_xy || !sizes_wh ||
      env->GetArrayLength(centers_xy) < 52 ||
      env->GetArrayLength(sizes_wh) < 52) {
    return;
  }
  jfloat* xy = env->GetFloatArrayElements(centers_xy, nullptr);
  jfloat* wh = env->GetFloatArrayElements(sizes_wh, nullptr);
  LOGI("nativeSetKeyGeometry: 26 keys");
  correction_set_key_geometry(xy, wh, 52);
  env->ReleaseFloatArrayElements(centers_xy, xy, JNI_ABORT);
  env->ReleaseFloatArrayElements(sizes_wh, wh, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeClearTaps(JNIEnv*,
                                                                     jclass) {
  correction_clear_taps();
}

JNIEXPORT jboolean JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeAllowsMemory(
    JNIEnv* env, jclass, jstring code) {
  if (!code) return JNI_FALSE;
  const char* chars = env->GetStringUTFChars(code, nullptr);
  if (!chars) return JNI_FALSE;
  const bool allowed = rime::CorrectionPriors::Instance().AllowsMemory(chars);
  env->ReleaseStringUTFChars(code, chars);
  return allowed ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeGetTier2Alternatives(
    JNIEnv* env, jclass, jstring j_code) {
  if (!j_code)
    return nullptr;
  const char* c = env->GetStringUTFChars(j_code, nullptr);
  if (!c)
    return nullptr;
  const std::string code(c);
  env->ReleaseStringUTFChars(j_code, c);
  const auto items = rime::CorrectionPriors::Instance().Tier2For(code);
  if (items.empty())
    return nullptr;
  jclass stringClass = env->FindClass("java/lang/String");
  if (!stringClass)
    return nullptr;
  jobjectArray arr = env->NewObjectArray(static_cast<jsize>(items.size()), stringClass, nullptr);
  if (!arr)
    return nullptr;
  for (size_t i = 0; i < items.size(); ++i) {
    jstring s = env->NewStringUTF(items[i].c_str());
    env->SetObjectArrayElement(arr, static_cast<jsize>(i), s);
    env->DeleteLocalRef(s);
  }
  return arr;
}

JNIEXPORT void JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeSetEnabled(JNIEnv*,
                                                                      jclass,
                                                                      jboolean on) {
  correction_set_enabled(on ? 1 : 0);
}

// 信道模型（channel.onnx）文件路径；语言侧证据用 schema 自己的词典（见注入补丁）
JNIEXPORT void JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeSetModelPaths(
    JNIEnv* env, jclass, jstring j_channel, jstring j_codes) {
  const char* c = j_channel ? env->GetStringUTFChars(j_channel, nullptr) : nullptr;
  const char* t = j_codes ? env->GetStringUTFChars(j_codes, nullptr) : nullptr;
  correction_set_model_paths(c, t);
  if (c) env->ReleaseStringUTFChars(j_channel, c);
  if (t) env->ReleaseStringUTFChars(j_codes, t);
  LOGI("model paths: channel=%s codes=%s", c ? c : "(null)", t ? t : "(null)");
}

// ---- 2) schema 补丁注入（幂等） ----
// 目标方案由 Kotlin 侧按配置筛选；本函数注入组件行与词典键，两者都在时跳过。
JNIEXPORT jboolean JNICALL
Java_com_kingzcheung_xime_correction_CorrectionNative_nativeEnsureCorrectedSchemaPatch(
    JNIEnv* env, jclass, jstring j_schema, jstring j_user_data_dir) {
  const char* schema_c = env->GetStringUTFChars(j_schema, nullptr);
  const char* dir_c = env->GetStringUTFChars(j_user_data_dir, nullptr);
  std::string schema(schema_c), dir(dir_c);
  env->ReleaseStringUTFChars(j_schema, schema_c);
  env->ReleaseStringUTFChars(j_user_data_dir, dir_c);

  const std::string schema_path = dir + "/" + schema + ".schema.yaml";
  std::string schema_content;
  if (!ReadFile(schema_path, &schema_content) || schema_content.empty()) {
    LOGI("schema file not found: %s", schema_path.c_str());
    return JNI_FALSE;
  }
  const std::string dict_name = PrimaryDictionaryOf(schema_content);
  if (dict_name.empty()) {
    LOGI("no translator/dictionary in schema, skip: %s", schema.c_str());
    return JNI_FALSE;  // 无主词典的方案（纯 reverse_lookup 等）不纠错
  }
  const std::string dict_key = "\"correction_translator/dictionary\": " + dict_name;
  const std::string custom_path = dir + "/" + schema + ".custom.yaml";
  std::string custom;
  ReadFile(custom_path, &custom);

  // 目标方案由 Kotlin 侧按配置筛选（xime.yaml correction.schemas）。
  // 幂等分两级：组件行与词典键都在才跳过（老补丁缺词典键 → 只补该键）。
  const bool has_component =
      schema_content.find("correction_translator") != std::string::npos ||
      custom.find("correction_translator") != std::string::npos;
  const bool has_dict_key = custom.find(dict_key) != std::string::npos;
  if (has_component && has_dict_key)
    return JNI_FALSE;  // 完整注入过

  std::vector<std::string> patch_lines;
  if (!has_component) {
    patch_lines = {
        "  \"engine/translators/@before 0\": correction_translator",
        "  \"correction/enable\": true",
        "  \"correction/mode\": append",
        "  \"correction/lambda\": 1.0",
        "  \"correction/margin\": 2.0",
        "  \"correction/min_off\": 0.3",
        "  \"correction/cross_row_penalty\": -0.7",
        "  \"correction/prefix_geo_gate\": true",
        "  \"correction/max_candidates\": 3",
        "  \"correction/min_code_length\": 2",
    };
  }
  // 词典键总要确保存在（老补丁升级 / 新注入都写）
  patch_lines.push_back("  " + dict_key);

  std::string base = custom;
  while (!base.empty() && (base.back() == '\n' || base.back() == '\r' || base.back() == ' '))
    base.pop_back();
  if (base.size() >= 3 && base.substr(base.size() - 3) == "...")
    base.resize(base.size() - 3);

  std::string patch_content;
  for (const auto& line : patch_lines)
    patch_content += line + "\n";

  std::string out;
  if (base.empty()) {
    out = "patch:\n" + patch_content;
  } else if (base.find("patch:") != std::string::npos) {
    out = base + "\n" + patch_content;
  } else {
    out = base + "\n\npatch:\n" + patch_content;
  }
  if (!WriteFile(custom_path, out)) {
    LOGE("failed to write %s", custom_path.c_str());
    return JNI_FALSE;
  }
  LOGI("injected correction_translator into %s", custom_path.c_str());
  return JNI_TRUE;
}

}  // extern "C"
