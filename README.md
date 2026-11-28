# 静字输入法

面向小米 14 Ultra（HyperOS 3、Android 16）的离线中文输入法。默认用 26 键简体全拼，附带 Rime 词库、常用标点、中英切换和本机候选排序。设置页用 Backdrop 绘制液态玻璃，并提供系统启用引导、试打、键盘高度和深浅主题。

## 安装与使用

1. 在 arm64 Android 13 或更新版本上打开签名 APK，并按 Android 提示安装。
2. 打开「静字输入法」，选择「打开系统设置」，启用「静字输入法」。
3. 返回应用，点「切换键盘」并选中「静字输入法」。在试打框输入 `nihao`，应能选中「你好」。第一次准备词库可能需要片刻。可以在飞行模式下完成初始化与试打。
4. 点选候选或用空格上屏。由应用声明的发送、搜索、完成等动作在没有待选拼音时才执行。长按空格可以打开系统键盘选择器。
5. 在「外观」里分别调节深浅两个方案的键盘高度，选择是否开启柔雾，改动自动保存。在「隐私」里可停用常用词记忆或清空词条。
6. 点键盘右下角打开剪贴板。在面板里点文本即可粘贴，也可以保存当前文本、删除单条或确认后清空本机历史。再次点右下角返回键盘。

柔雾键盘默认启用。键盘所在窗口支持 Android 的跨窗口模糊时，底下的应用画面由系统模糊后透过中性色托盘。其余场景使用本地绘制的灰阶柔雾。密码键盘使用实色。数字与符号小标记可通过长按对应键输入。

浅色和深色的字母键帽透明度以 WeType UI Enhanced 的公开外观参数为参考。操作键和首选候选通过明暗对比突出，托盘带圆角亮边。[WeType UI Enhanced](https://github.com/NEORUAA/WeType_UI_Enhanced#效果预览) · [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)

## 数据与权限

APK 不申请联网权限。词库随包安装，拼音和候选始终在设备上计算。常用词记忆默认开启，只保存已确认的汉字词条、拼音编码和选用次数。关闭记忆后停止使用个人词库，清空操作会移除已有词条。个人词库存放在 Android 应用私有免备份目录。系统标记的密码框、请求禁止学习的输入框与设置试打框均跳过个人词库。上屏内容会交给当前输入应用。

剪贴板在打开面板时读取当前文本。普通输入框内，通过面板粘贴成功或点选「保存」后，文本进入本机历史，最多 20 条。历史由 Android Keystore 中的密钥进行 AES-GCM 加密，条目保存或最近使用 24 小时后过期，下次读取历史时移除。升级时将旧历史迁移为加密格式。请求禁止个性化的输入框可临时粘贴。应用已标记为敏感的剪贴板条目会跳过，系统标记的密码框会隐藏入口。历史保存在应用私有存储中，排除在备份和设备迁移之外。

词库启动最多等待 15 秒，已启动词库的查询最多等待 1.5 秒。超时或加载失败时允许直接输入原始字母，通过键盘上的「重试」恢复词库。正在运行的原生任务结束前，重试入口会显示说明。

## 构建

需要 JDK 21、Android SDK 36、Android NDK r28c（28.2.13676358）、CMake 3.22 或更新版本、Ninja、Python 3、C/C++ 宿主编译器及 Bash。首次构建需要访问 Maven 仓库和构建脚本中的上游归档。APK 运行时所需的数据随包提供。

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintRelease
```

默认从 `$ANDROID_HOME/ndk/28.2.13676358` 查找 NDK，也可指定 `ANDROID_NDK_HOME`。构建脚本校验 Rime、OpenCC、词库及原生依赖的归档 SHA-256，生成 arm64-v8a 库、离线资源和许可文本。可选设置 `RIME_DOWNLOAD_CACHE` 复用归档缓存。

发行 APK 由 `app/build/outputs/apk/release/app-release-unsigned.apk` 签名生成。使用 SDK 36 的 `zipalign -P 16 -f 4` 对齐后，用 `apksigner sign` 加签，再用 `apksigner verify` 验证。后续覆盖安装请沿用原签名密钥。

第三方源码与许可索引见 [third-party.txt](app/src/main/assets/licenses/third-party.txt)。

构建后执行 `scripts/test-rime-host.sh`，可用同一套拼音引擎和随包资源在宿主机检查组词、组句、简体输出与分段选词。用 `scripts/verify-apk.sh 路径.apk` 验证签名、16 KB 对齐、联网权限与离线词库文件。

`./gradlew :app:testDebugUnitTest` 包含 Android 16 框架回归测试，覆盖查询超时、排队上屏、提交失败、输入重启、密码键盘、剪贴板加密迁移和过期。该任务可独立执行，原生库与词库由 APK 打包任务准备。第一次运行测试需下载 Robolectric 的 Android 框架。`scripts/test-jni-host.sh` 用 JDK 的 JNI 头文件检查实际桥接层的 UTF-8 转换，覆盖补充平面字符和异常字节序列。

## 线程与资源约定

键盘状态、窗口效果和编辑器提交在主线程处理。Rime 初始化、查询及个人词频数据库操作由单个工作线程串行处理，原生 session 另有互斥保护。查询序号用于丢弃过时回调，看门狗负责解除前端等待，原生任务继续受串行限制。

候选尚未返回时，空格等确认操作等待对应查询，后续输入按顺序暂存。队列达到上限时尝试提交原始拼音并继续处理输入。来自同一编辑器、类型和隐私标志一致且选区匹配的重启请求会保留组合串。

`noBackupFilesDir/rime-v1` 保存随包复制的词库与编译输出。更换词库或方案格式时需要递增目录版本，或提供显式迁移，个人词频数据库独立保存。诊断日志仅包含处理阶段及异常类型。

GitHub 的 Android checks 工作流执行构建、单测、Lint、离线引擎和 JNI 转换检查。版本变化见 [CHANGELOG.md](CHANGELOG.md)。
