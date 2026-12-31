# RsBox Native · native.1 交接

## 1. 当前总目标与验收标准

在 SBR main 的 4b1e646 上并行实现可共存的 Kotlin、Compose、Miuix 原生首页，以独立分支可复建、arm64 测试 APK 可安装、配置可导入、VPN 可反复通断及后台保持、三档玻璃可切换并有可复查的性能对照方法为验收条件。

## 2. 已完成改动清单

以下路径相对 SBR 仓库根目录。分支 native-compose 仅新增文件，原应用和内核未改。

- `.github/actions/build-native-core/action.yml` 固定 netlab-core 9388a5495908924e7572affbb519ed3c2090d511，编译 Rust、反向 JNI、tsnet。 `.github/workflows/native-compose.yml` 为分支独立 CI，使用原正式签名 Secrets，上传验证过的 APK。
- `native/settings.gradle.kts`、`native/gradle.properties`、`native/.gitignore`、`native/app/build.gradle.kts` 提供独立工程、stageBridge、stageAtlas、verifyNative 和签名配置。
- `native/app/src/main/AndroidManifest.xml`、`native/app/src/main/aidl/com/sbr/nativeapp/ICore.aidl` 声明 :core 与 Binder 接口。资源为 `native/app/src/main/res/drawable/ic_rs.xml` 和 `native/app/src/main/res/values/style.xml`。
- 以下 Kotlin 文件位于 `native/app/src/main/kotlin/com/sbr/nativeapp/`。Core.kt 中的 CoreBinderService、TunnelService、startEngine、openTun、tick、resolveExit、shutdown 提供内核启动、TUN、采样、模式与回收。MainActivity.kt 处理系统授权、绑定、状态与预测返回。Storage.kt 负责导入和持久化。Model.kt 的 Config、Meter、Dashboard 处理运行配置、差分和状态。
- 同一目录的 Home.kt、Details.kt、Icons.kt 实现首页、全屏详情、LayoutEditor、SwipeDelete 和图标。Glass.kt 的 SurfacePanel 与 Blur33.kt 的 Blur33 实现局部毛玻璃和折射。Earth.kt 的 Earth.image 绘制离线地图。
- `native/app/src/test/kotlin/com/sbr/nativeapp/ModelTest.kt` 提供 9 项单元测试。 `native/tools/compare.py` 生成性能 CSV。 `native/README.md`、`native/REPORT.md` 与根目录 `HANDOFF.md` 提供复建、试验和交接说明。

## 3. 已运行验证与真实结果

- `cargo build --locked --release -p sing-box-ffi --target aarch64-linux-android`、反向 JNI 和 tsnet 均成功，JNI Scoped 导出 3 个，三库加载段 16 KiB 对齐。
- `./gradlew -p native :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` 成功，9/9 通过，Lint 0 错误、24 警告。 `apksigner verify` 和 `aapt dump badging` 确认测试签名 v2、包名 com.sbr.box.native、版本 native.1、arm64-v8a。
- Android 15 模拟器安装、SAF 导入临时直连配置、系统授权成功。修正首次断开后重启失败，随后同进程连续 3 轮通断通过。TCP 收到 16,393 字节，切换模式和左滑退出仍保持 VPN。Android 12 完成导入和一轮通断，极致与标准的采样截图区域相同。实测排序、左滑删除和重开持久化。
- 先前环境报错包括 `Timeout while connecting UiAutomation` 和系统应用无响应，待资源空闲后关闭测试镜像弹窗并降分辨率完成复测。普通 shell 的 ip link 返回 `request send failed: Permission denied`，使用 dumpsys connectivity 中的系统 VPN 和 tun0 验证。远端写入预检为 `could not read Username`，用户确认仅本地交付。无剩余的本批编译错误。

## 4. 未完成事项与下一步第一条指令

1. 接手首条指令为 `git status --short --branch`。如从源码包恢复分支，先按照 native/README.md 在有对应 main 基点的克隆中验证、导入 native-compose.bundle。直接复建可从同批 APK 取三库。
2. 真机上按 native/REPORT.md 同步比对两版 Release 的 FrameTimeline 和内存，优先验证长期滚动、网络切换、API 26–30 软件降级以及真实用户配置的适配。测试设备上使用自有本地配置，不要上传节点。
3. 只有用户另行授权远端交付时再推送并运行正式签名 CI，校验现版证书指纹。本批用户选择不推送、不发布，未取得正式包。

## 5. 关键约束与已排雷结论

- 不修改 Flutter、netlab-core 和原有 workflow，不引入第三方客户端代码素材。无密钥、订阅、用户节点或私有配置进仓。源码包中只附新增分支的增量 bundle。
- nativeStart 会认领新代次。不要在它之前向已停止的旧代次发送无标签 STARTING。openTun 内仅回报必要的生命周期，不在反向回调中同步读取状态。客户端保存原始 ParcelFileDescriptor，内核自己复制。
- Miuix Blur 0.9.4 要求 API 33，所有该库调用只在 Blur33.kt。无档不录制，旧系统使用局部降级。打包后定位库可能是 exit-geo.bin。MAP 不捏造坐标，未启动不查询 IP。
- 不使用过载模拟器的 HWUI 数据宣称优于 Flutter。尚未做像素级对照、真机性能和正式签名验收。
