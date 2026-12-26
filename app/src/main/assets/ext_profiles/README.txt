DashRoot 临时会话三线 Profile 目录规范
========================================

1. 原厂 A15 / A16（43499 · GhostLock / libghostlock.so）
   - 内置目录：app/src/main/assets/profiles/gki_*.bin
   - 保持既有路径零改动。

2. 原厂 A17（98260 · TB322-Ext / libtb322root.so）
   - 内置目录：app/src/main/assets/ext_profiles/98260/
   - 说明：当前 6.6.139 内核配置内嵌于 libtb322root.so；保留此目录用于归档与后续扩展。

3. 第三方已知移植 ROM（Re98260 · libtb322ext.so，纯外置 C982 v4 + kallsyms）
   - 内置目录：app/src/main/assets/ext_profiles/Re98260/
   - 设备端热加载目录：/storage/emulated/0/TempFiles/ExtProfiles/Re98260/
   - 存放方式（二选一均可，按完整 uname -r 精确匹配，不设哈希门禁）：
     a) 在 manifest.json 的 profiles 数组中登记 file (.c982) 与 kallsyms (.txt)；
     b) 直接成对放入 kernel-<tag>.c982 与 kallsyms-<tag>.txt，DashRoot 会自动解析 C982 v4 头部中的完整 release 字符串并自动配对同名 kallsyms。
