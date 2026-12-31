# RsBox Native · native.2

Android 原生验证分支，包名 `com.sbr.box.native`，arm64-v8a，Android 8.0 起。源码包在根目录保留 Gradle Wrapper、SBR 主机桥、两个地图资产、GPL 许可与构建工作流。无需安装 Flutter。测试包与现版可共存，Android 同一用户同时仅有一个普通 VPN。请先断开现版。

## 安装和使用

1. 安装随附测试 APK。在首页点顶栏的配置名，进入「导入本地配置」，选择可信的 sing-box JSON 文件。可先用只有直连出站的本地配置验证。单文件上限 4 MiB，需具备 outbounds 或 endpoints，至多一个 TUN。内核校验通过才会保存。文件内自带的规则、网络访问、远程资源或测速策略仍按其内容执行。
2. 点整张连接卡，同意 Android 系统 VPN 授权。等待界面显示计时，系统 VPN 和真实流量。启动后会通过当前路由访问 ipify 获取出口 IP，外部服务不可用不会伪造 IP 或位置。点卡片再次断开。返回桌面保留前台 VPN，可从应用或通知断开。
3. 铅笔打开卡片编辑，拖动手柄排序、左滑后删除，移除后可重新添加。工具页进入主题。极致折射需要 Android 13，旧版使用毛玻璃。

4. 底栏可点按。也可以从当前选中胶囊横向拖动，松手吸附到最近一格。小于半格回原位。极致档有独立的胶囊折射和渐变高光，标准与无档保持原有选中色。
5. 在「代理」点「节点列表」或代理页地图。未选择配置时可以直接导入。导入后只读当前配置的名称和类型，包含 endpoints。直连、拦截、DNS 与出站组不算作本地节点。列表不测速，不发出网络请求。名称来自文件里的 tag，含敏感名称的设备请自行遮挡截图。
6. 同包同签名的第 1 批 debug 版可用 `adb install -r /path/to/RsBox-native.2-arm64-debug.apk` 覆盖安装。更换签名前先保留自己的配置原件。

## 本地分支

源码 ZIP 的 `native-compose.bundle` 只包含相对 SBR main 的新增提交。先在拥有基点 `4b1e646feb88c00531d29575f401f303cbf9e97e` 的 SBR 克隆中执行下列命令，替换文件路径。若本地已存在该分支，直接查看已有分支，勿覆盖。

```sh
git bundle verify /path/to/native-compose.bundle
git fetch /path/to/native-compose.bundle refs/heads/native-compose:refs/heads/native-compose
git switch native-compose
```

也可在基于 main 基点建立的独立开发分支上用 `git apply --check /path/to/changes.patch` 检查完整补丁。已有第一批提交 `b6bf66d` 的干净工作区只需在 native-compose 上运行以下命令。补丁与 bundle 任选一种。

```sh
git apply --check /path/to/batch2.patch
git apply /path/to/batch2.patch
```


## 构建

工程目录为 `native/`。推荐 JDK 21，已用 JDK 17 验证。安装 Android SDK 37.2、Build Tools 37.0.0 和 36.0.0，配置 ANDROID_HOME。使用 Linux CI 的完整构建步骤见 `.github/actions/build-native-core/action.yml` 和 `.github/workflows/native-compose.yml`。本地可按下列步骤使用已构建的同一组库。

```sh
chmod +x gradlew
./gradlew -p native :app:testDebugUnitTest :app:lintDebug
# 如仅复建应用，先从本次已校验的测试 APK 提取三个同版本的 arm64 库。
mkdir -p native/app/src/main/jniLibs/arm64-v8a
unzip -jo /path/to/RsBox-native.2-arm64-debug.apk 'lib/arm64-v8a/libsingbox_ffi.so' 'lib/arm64-v8a/libsbr_jni.so' 'lib/arm64-v8a/libsbtsnet.so' -d native/app/src/main/jniLibs/arm64-v8a
./gradlew -p native :app:assembleDebug
```

直接从内核构建时检出 netlab-core 的指定提交到 `rust-core/`，执行 composite action 中的 Rust、反向 JNI 与 tsnet 构建步骤。三库构建后放入 `native/app/src/main/jniLibs/arm64-v8a/`，构建会检查非空。Rust 源码、签名材料、配置和订阅均不包含在源码包中。覆盖同包名安装要求相同证书。将测试签名切换为正式签名前请自行保留本地配置。

ZIP 中的 `evidence/` 含对照图、原图、检查明细与离线复核脚本。安装 Pillow 后可用 `python3 evidence/verify_visuals.py` 核对随包图片。仅构建应用时无需 Python。详细测试证据、限制和性能采集方法见 `native/REPORT.md`，续接见根目录 `HANDOFF.md`。
