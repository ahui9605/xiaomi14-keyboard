# App ProGuard rules
-dontobfuscate

-optimizations !class/merging/*

# Keep utility classes used by Application and services
-keep class com.kingzcheung.xime.util.** { *; }

-dontwarn com.sun.nio.file.**
-dontwarn kotlin.Cloneable$DefaultImpls

# 插件系统（宿主侧 com.kingzcheung.xime.plugin.* + plugin-core）整体保留：
# JS 桥/序列化/动态约定多，防止 R8 裁剪造成 release 行为缺失
# （库侧自完备规则见 plugin-core/consumer-rules.pro）
-keep class kotlin.Metadata { *; }

-keep class com.kingzcheung.xime.plugin.** { *; }
-keepclassmembers class com.kingzcheung.xime.plugin.** { *; }

-keep class com.kingzcheung.xime.rime.** { *; }
-keep class com.kingzcheung.xime.**Jni** { *; }

# ExecuTorch：JNI 侧按类名字符串反射查找 Module/Tensor/EValue 与各 Tensor 子类，
# 被 R8 裁剪或改名后会在 forward 时抛 NoSuchMethodError（表现为 libfbjni 的
# logassert("ptr") → SIGABRT）。整体保留，不做混淆。
-keep class org.pytorch.executorch.** { *; }
-keepclassmembers class org.pytorch.executorch.** { *; }
-keep class com.facebook.jni.** { *; }
-keep class com.facebook.fbjni.** { *; }
-dontwarn org.pytorch.executorch.**
-dontwarn com.facebook.jni.**
-dontwarn com.facebook.fbjni.**

-keepattributes SourceFile,LineNumberTable

-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean

-processkotlinnullchecks remove
# 跨设备剪贴板 P2P：JNI 按类名/方法名查找符号，混淆后 native 方法会失联
-keep class com.kingzcheung.xime.p2p.P2pNative { *; }

# 英文纠错（BRO-467）：HeliBoard 4.2 的 libjni_latinime.so 在 JNI_OnLoad 里按完整类名、
# 方法名和签名 RegisterNatives 五个类（BinaryDictionary、DicTraverseSession、ProximityInfo、
# BinaryDictionaryUtils、WordInputEventForPersonalization），native 侧还按字段名读
# WordInputEventForPersonalization。整包保留，不裁不改名。
-keep class com.android.inputmethod.** { *; }
-keepclassmembers class com.android.inputmethod.** { *; }
-keep class com.kingzcheung.xime.service.english.HeliNative { *; }
