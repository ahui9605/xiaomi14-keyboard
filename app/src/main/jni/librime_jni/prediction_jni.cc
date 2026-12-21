// 内置词级联想库的 JNI 读取端。
//
// 只做「按上下文精确查一次，返回候选文本数组」：不注册 schema processor，
// 不碰 Rime 的 Context / 组合态，避免与现有候选状态机抢 Context。
// 数据格式见 tools/prediction/build_word_predict_db.py 的头注释。
#include <jni.h>
#include <android/log.h>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include <sys/stat.h>

#include "darts.h"

#define WP_LOG_TAG "XimeWordPredict"
#define WP_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, WP_LOG_TAG, __VA_ARGS__)

namespace {

constexpr char kMagic[] = "Rime::WordPredict/1.0";
constexpr size_t kHeaderSize = 56;
constexpr size_t kReserved = 1024;
constexpr size_t kEntrySize = 8;

struct Entry {
  uint32_t text_offset;
  uint16_t text_len;
  int16_t prior_x1000;
};

// Darts::DoubleArray 禁止拷贝/赋值，只能整块用指针持有。
struct Database {
  std::vector<char> blob;
  uint32_t key_trie_offset = 0;
  uint32_t entry_pool_offset = 0;
  uint32_t text_pool_offset = 0;
  uint32_t text_pool_size = 0;
  std::unique_ptr<Darts::DoubleArray> trie;
};

std::unique_ptr<Database> g_db;
std::mutex g_mutex;

template <typename T>
bool read_at(const std::vector<char>& blob, size_t offset, T* out) {
  if (offset + sizeof(T) > blob.size()) return false;
  std::memcpy(out, blob.data() + offset, sizeof(T));
  return true;
}

}  // namespace

extern "C" {

// 打开数据库；成功返回 true。文件缺失、截断或 magic 不符都返回 false（调用方据此回退）。
JNIEXPORT jboolean JNICALL
Java_com_kingzcheung_xime_association_BuiltinWordPredictEngine_nativeOpen(
    JNIEnv* env, jobject, jstring path) {
  std::lock_guard<std::mutex> lock(g_mutex);
  g_db.reset();
  if (path == nullptr) return JNI_FALSE;
  const char* cpath = env->GetStringUTFChars(path, nullptr);
  if (cpath == nullptr) return JNI_FALSE;
  const std::string file_path(cpath);
  env->ReleaseStringUTFChars(path, cpath);

  struct stat st {};
  if (::stat(file_path.c_str(), &st) != 0 || st.st_size <= 0) {
    WP_LOGE("predict db missing: %s", file_path.c_str());
    return JNI_FALSE;
  }
  FILE* fp = ::fopen(file_path.c_str(), "rb");
  if (fp == nullptr) {
    WP_LOGE("cannot open predict db: %s", file_path.c_str());
    return JNI_FALSE;
  }
  auto db = std::make_unique<Database>();
  db->blob.resize(static_cast<size_t>(st.st_size));
  const size_t got = ::fread(db->blob.data(), 1, db->blob.size(), fp);
  ::fclose(fp);
  if (got != db->blob.size() || db->blob.size() < kHeaderSize + kReserved) {
    WP_LOGE("predict db truncated: %s", file_path.c_str());
    return JNI_FALSE;
  }
  if (std::memcmp(db->blob.data(), kMagic, sizeof(kMagic) - 1) != 0) {
    WP_LOGE("predict db magic mismatch: %s", file_path.c_str());
    return JNI_FALSE;
  }

  uint32_t trie_offset = 0, trie_units = 0, entry_pool = 0, entry_count = 0;
  uint32_t text_offset = 0, text_size = 0;
  if (!read_at(db->blob, 32, &trie_offset) || !read_at(db->blob, 36, &trie_units) ||
      !read_at(db->blob, 40, &entry_pool) || !read_at(db->blob, 44, &entry_count) ||
      !read_at(db->blob, 48, &text_offset) || !read_at(db->blob, 52, &text_size)) {
    return JNI_FALSE;
  }
  if (trie_units == 0 ||
      static_cast<size_t>(trie_offset) + static_cast<size_t>(trie_units) * 4 > db->blob.size() ||
      static_cast<size_t>(entry_pool) > db->blob.size() ||
      static_cast<size_t>(text_offset) + text_size > db->blob.size()) {
    WP_LOGE("predict db layout invalid");
    return JNI_FALSE;
  }

  db->key_trie_offset = trie_offset;
  db->entry_pool_offset = entry_pool;
  db->text_pool_offset = text_offset;
  db->text_pool_size = text_size;
  db->trie = std::make_unique<Darts::DoubleArray>();
  db->trie->set_array(db->blob.data() + trie_offset, trie_units);
  WP_LOGE("predict db opened: keys=%u entries=%u", trie_units, entry_count);
  g_db = std::move(db);
  return JNI_TRUE;
}

// 按上下文精确查候选；未命中返回空数组。
JNIEXPORT jobjectArray JNICALL
Java_com_kingzcheung_xime_association_BuiltinWordPredictEngine_nativeLookup(
    JNIEnv* env, jobject, jstring context, jint limit) {
  std::lock_guard<std::mutex> lock(g_mutex);
  jclass string_class = env->FindClass("java/lang/String");
  if (string_class == nullptr) return nullptr;
  jobjectArray empty = env->NewObjectArray(0, string_class, nullptr);
  if (string_class != nullptr) env->DeleteLocalRef(string_class);
  if (!g_db || !g_db->trie || context == nullptr) return empty;

  const char* raw = env->GetStringUTFChars(context, nullptr);
  if (raw == nullptr) return empty;
  const std::string key(raw);
  env->ReleaseStringUTFChars(context, raw);
  if (key.empty()) return empty;

  const int offset = g_db->trie->exactMatchSearch<int>(key.c_str());
  if (offset <= 0) return empty;

  uint32_t count = 0;
  if (!read_at(g_db->blob, static_cast<size_t>(offset), &count)) return empty;
  const uint32_t limit_u = limit > 0 ? static_cast<uint32_t>(limit) : count;
  if (count > limit_u) count = limit_u;
  if (static_cast<size_t>(offset) + 4 + static_cast<size_t>(count) * kEntrySize >
      g_db->blob.size()) {
    return empty;
  }

  std::vector<std::string> texts;
  texts.reserve(count);
  for (uint32_t i = 0; i < count; ++i) {
    Entry entry{};
    if (!read_at(g_db->blob, static_cast<size_t>(offset) + 4 + i * kEntrySize, &entry)) break;
    if (static_cast<size_t>(entry.text_offset) + entry.text_len > g_db->text_pool_size) continue;
    texts.emplace_back(g_db->blob.data() + g_db->text_pool_offset + entry.text_offset,
                       entry.text_len);
  }

  jclass cls = env->FindClass("java/lang/String");
  if (cls == nullptr) return empty;
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(texts.size()), cls, nullptr);
  env->DeleteLocalRef(cls);
  if (result == nullptr) return empty;
  for (size_t i = 0; i < texts.size(); ++i) {
    jstring item = env->NewStringUTF(texts[i].c_str());
    env->SetObjectArrayElement(result, static_cast<jsize>(i), item);
    env->DeleteLocalRef(item);
  }
  return result;
}

JNIEXPORT void JNICALL
Java_com_kingzcheung_xime_association_BuiltinWordPredictEngine_nativeClose(
    JNIEnv*, jobject) {
  std::lock_guard<std::mutex> lock(g_mutex);
  g_db.reset();
}

JNIEXPORT jboolean JNICALL
Java_com_kingzcheung_xime_association_BuiltinWordPredictEngine_nativeIsOpen(
    JNIEnv*, jobject) {
  std::lock_guard<std::mutex> lock(g_mutex);
  return g_db ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
