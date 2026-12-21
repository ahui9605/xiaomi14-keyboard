# 脚本索引

所有脚本都从 **仓库根** 调用；脚本内部已按自身位置定位仓库根，可从任意目录执行。

## build/ —— 构建

| 脚本 | 用途 |
|---|---|
| `../build-apk.bat` | Windows：构建按 ABI 分开的已签名 release APK，产物复制到 `dist/` |
| `build-plugins.sh` / `build-plugins.ps1` | 编译并打包全部 TS 插件为 xipk，`--with-assets` 同时同步到 APK assets |
| `build-p2p-android.sh` | 交叉编译 libximep2p 为 Android JNI 库（四个 ABI） |

## dev/ —— 本机调试

| 脚本 | 用途 |
|---|---|
| `clear-plugins.sh` / `clear-plugins.ps1` | 清除设备上主应用的插件数据与注册表 |
| `install-release.ps1` | 安装 release 版主应用与插件（`-Action all\|app\|plugins\|uninstall`） |

## test/ —— 测试

| 脚本 | 用途 |
|---|---|
| `run-tests.sh` | 封装常用测试命令：`unit` / `instrumented` / `all` / `coverage` |

## tools/ —— 辅助工具

| 脚本 | 用途 |
|---|---|
| `generate-icons.py` | 由 `docs/branding/app-icon.svg` 生成各密度图标、自适应图标与上架图 |
| `export_ngram.py` | 把导出的 n-gram JSON 转成训练语料 |
| `merge_base_dict.py` | 合并基础词典 |

## 相关

- 构建与测试的主入口仍是 Gradle（`./gradlew`），插件构建用 `xipm`（见 [tools/xime-plugin/README.md](../tools/xime-plugin/README.md)）。
