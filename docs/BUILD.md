# 构建与签名（Windows）

依赖：JDK 21、Android SDK Platform 35 的 `android.jar`、Android 35 Build Tools（aapt2、D8、zipalign、apksigner）和 libxposed API 102 的 classes JAR。libxposed 仅用于编译，不打入 APK。无需 Python、联网或连接手机。

从项目目录运行：

```powershell
# 仅跑纯 Java 单元测试（只需 JDK）
.\build.ps1 -TestOnly -JdkHome "C:\Java\jdk-21"

# 执行测试、构建、对齐、签名和验证
.\build.ps1 -JdkHome "C:\Java\jdk-21" `
  -BuildTools "C:\Android\Sdk\build-tools\35.0.0" `
  -AndroidJar "C:\Android\Sdk\platforms\android-35\android.jar" `
  -XposedApiJar "C:\deps\libxposed-api-102.jar"
```

在原工作区可直接运行 `.\build.ps1`：脚本会尝试使用相邻目录 `.apk-toolchain` 和 `neo11-build-tools` 里的工具。非交互 Windows PowerShell 可用 `powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File .\build.ps1`，只对该进程生效。

默认生成 `build/IqooDirectCharge-test.apk`，由独立的本地测试密钥签名。验证脚本检查 v2/v3 签名、ZIP 对齐、DEX、三项 Modern Xposed 元数据和 APK 摘要。测试密钥位于忽略的 `build/`，不随源码分发。

正式发布使用独立的持久密钥，设置 `IQOO_DIRECT_CHARGE_KEYSTORE`（项目外的绝对路径）、`IQOO_DIRECT_CHARGE_KEY_ALIAS`、`IQOO_DIRECT_CHARGE_STORE_PASSWORD`，再传 `-Release`。可选 `IQOO_DIRECT_CHARGE_KEY_PASSWORD`、`IQOO_DIRECT_CHARGE_KEYSTORE_TYPE`。输出为 `build/IqooDirectCharge-release.apk`；不把密码写入命令或仓库。

正式签名与测试签名不同，Android 不允许正式包覆盖不同签名的同包测试版；迁移时先卸载测试版再装正式包。首发前先完成真机矩阵并保留对应源码版本和 SHA-256。
