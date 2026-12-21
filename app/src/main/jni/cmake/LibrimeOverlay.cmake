# librime 覆盖层（fork 可持久分发的 native 补丁）
#
# 背景：T9 大词库性能、userdb 真损坏修复、迭代器堆序这几项改动落在 librime 子模块里。
# 子模块是独立仓库，本地改动不随父仓库分发（CI 还按 SHA 拉上游 fork，改了也会被覆盖）。
# 因此这里不靠「未提交的子模块改动」，而是在 configure 阶段把补丁应用到检出目录：
#   1) librime-overlay/patches/*.patch —— 可审阅的补丁（相对 fork 子模块基线 c1832503）
#   2) librime-overlay/src/**         —— 应用后的完整文件副本，configure 实际写入的内容
#   3) librime-overlay/manifest.sha256 —— 基线/改后哈希，子模块被换成别的版本时直接失败
#
# 幂等：当前文件哈希等于改后值即跳过；既不是基线也不是改后值（子模块被换版本）则报错，
# 这样不会静默覆盖上游未来对同一文件的改动。

set(LIBRIME_OVERLAY_DIR "${CMAKE_SOURCE_DIR}/librime-overlay")
set(LIBRIME_SRC_DIR "${CMAKE_SOURCE_DIR}/librime/src")

if(NOT EXISTS "${LIBRIME_OVERLAY_DIR}/manifest.sha256")
  message(FATAL_ERROR "librime-overlay 缺失：${LIBRIME_OVERLAY_DIR}")
endif()

# 清单是纯数据：每行 `相对路径 基线哈希 改后哈希`（分隔符单空格或空白）
file(STRINGS "${LIBRIME_OVERLAY_DIR}/manifest.sha256" LIBRIME_OVERLAY_LINES
     ENCODING UTF-8)
set(LIBRIME_OVERLAY_TOTAL 0)
set(LIBRIME_OVERLAY_ALREADY 0)

# 换行归一化后算 SHA256。
#
# Windows 检出 CRLF、Linux（CI）检出 LF，同一份源码按字节算哈希会得到两个值，
# 清单里的基线/改后哈希就对不上，configure 会直接 FATAL_ERROR（cmake 退出 1）。
# 统一按 LF 计算，manifest 也只记录 LF 哈希，跨平台一致。
function(librime_overlay_normalized_sha256 path out_var)
  file(READ "${path}" content)
  string(REPLACE "\r\n" "\n" content "${content}")
  string(SHA256 sha "${content}")
  set(${out_var} "${sha}" PARENT_SCOPE)
endfunction()

foreach(line IN LISTS LIBRIME_OVERLAY_LINES)
  string(STRIP "${line}" line)
  if(line STREQUAL "" OR line MATCHES "^#")
    continue()
  endif()
  string(REGEX MATCHALL "[^ \t]+" fields "${line}")
  list(LENGTH fields field_count)
  if(field_count LESS 3 OR field_count GREATER 4)
    message(FATAL_ERROR "librime-overlay/manifest.sha256 行格式错误：${line}")
  endif()
  list(GET fields 0 rel_path)
  list(GET fields 1 base_sha)
  list(GET fields 2 patched_sha)
  if(field_count GREATER 3)
    list(GET fields 3 patch_file)
  else()
    set(patch_file "")
  endif()
  math(EXPR LIBRIME_OVERLAY_TOTAL "${LIBRIME_OVERLAY_TOTAL} + 1")
  set(target_file "${LIBRIME_SRC_DIR}/${rel_path}")
  set(overlay_file "${LIBRIME_OVERLAY_DIR}/src/${rel_path}")
  if(NOT EXISTS "${target_file}")
    message(FATAL_ERROR "librime 覆盖层目标不存在：${target_file}（子模块未初始化？）")
  endif()
  librime_overlay_normalized_sha256("${target_file}" cur_sha)
  if(cur_sha STREQUAL patched_sha)
    math(EXPR LIBRIME_OVERLAY_ALREADY "${LIBRIME_OVERLAY_ALREADY} + 1")
    continue()
  endif()
  if(NOT cur_sha STREQUAL base_sha)
    message(FATAL_ERROR
      "librime 覆盖层基线不匹配：${rel_path}\n"
      "  期望基线 ${base_sha}\n"
      "  期望改后 ${patched_sha}\n"
      "  当前文件 ${cur_sha}\n"
      "说明子模块已换成别的版本：请先重读补丁并更新 manifest.sha256，不要盲目覆盖。")
  endif()
  if(NOT EXISTS "${overlay_file}")
    message(FATAL_ERROR "librime 覆盖层缺少副本：${overlay_file}")
  endif()
  # 优先用补丁：补丁能套用就说明上游结构没变，套不上时再退回整文件副本。
  # （补丁与副本由同一轮修改生成，结果哈希相同，manifest 会再校验一次。）
  execute_process(
    COMMAND git apply --whitespace=nowarn "${LIBRIME_OVERLAY_DIR}/patches/${patch_file}"
    WORKING_DIRECTORY "${CMAKE_SOURCE_DIR}/librime"
    RESULT_VARIABLE patch_result
    OUTPUT_QUIET ERROR_QUIET)
  set(applied_by "patch")
  if(patch_result EQUAL 0)
    librime_overlay_normalized_sha256("${target_file}" new_sha)
  endif()
  # 补丁失败、或补丁“成功”但结果不符（例如 -p 层级/换行差异）时，一律退回整文件副本。
  if(NOT patch_result EQUAL 0 OR NOT new_sha STREQUAL patched_sha)
    configure_file("${overlay_file}" "${target_file}" COPYONLY)
    set(applied_by "copy")
    librime_overlay_normalized_sha256("${target_file}" new_sha)
  endif()
  if(NOT new_sha STREQUAL patched_sha)
    message(FATAL_ERROR "librime 覆盖层写入后哈希不符：${rel_path}（${applied_by}）")
  endif()
  message(STATUS "librime overlay applied: ${rel_path} (${applied_by})")
endforeach()

if(LIBRIME_OVERLAY_ALREADY GREATER 0)
  message(STATUS "librime overlay: ${LIBRIME_OVERLAY_ALREADY}/${LIBRIME_OVERLAY_TOTAL} 个文件此前已应用（幂等跳过）")
endif()
