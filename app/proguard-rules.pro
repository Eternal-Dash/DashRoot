# 关闭名称混淆，保留可读堆栈与全部枚举/持久化名称；允许 R8 对三方库执行常规裁剪与字节码优化。
-dontobfuscate

# 保留存活类与成员的泛型签名、嵌套关系与注解元数据。
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,AnnotationDefault

# 完整保留本应用包内全部类、枚举、页面、工作器及底层组件，杜绝误裁与枚举恢复回归。
-keep class com.dashroot.ui.** { *; }

# 保留预编译 libadb.so JNI_OnLoad 注册的 SPAKE2 桥接类与方法。
-keep class moe.shizuku.manager.adb.** { *; }

# 显式保留 AndroidManifest 中声明的 FileProvider。
-keep class androidx.core.content.FileProvider { *; }

# 保留外部/库级 JNI native 方法声明。
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
