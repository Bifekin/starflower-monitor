# Android 客户端 0.12.5

本原生 Java 工程支持 Android 11（API 30）及以上，compileSdk / targetSdk 为35。
使用 JDK 17、Gradle 8.9、Android SDK Platform 35，Android Gradle Plugin 8.7.3。

在本目录执行：

```sh
gradle :app:assembleDebug
```

或使用 Android Studio 打开本目录，安装提示需要的 SDK 后构建。
项目未包含 Gradle Wrapper，请自行安装上述 Gradle 版本。
ONNX Runtime Android 1.24.3 从 Maven 获取；OCR 模型与匹配素材位于 app/src/main/assets。

发布版源码清除了私人预设邮箱。邮件默认关闭，使用时在 APP 内填写自己的 SMTP 用户名、发件地址、收件地址及授权码。
服务器地址、上传码和查看码同样通过界面配置。
本仓库不含原发行版签名密钥，自行编译的 APK 不能直接覆盖使用其他签名安装的版本。
覆盖不兼容时请先妥善保存尚未上传的数据和配置，再决定安装方式。

第三方模型和运行库许可证见 NOTICE.md 及 assets/licenses/。
