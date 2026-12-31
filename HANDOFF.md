# RsBox 原生版 · native.2 交接

## 1. 当前总目标与验收标准

在第一批 native-compose 上保持圆角和间距，极致档看得出局部折射、标准保留磨砂、无档不采样，胶囊可拖可点并吸附，染色卡无白色双描边，配置能导入、节点列表能打开，提供可复建 ZIP、测试 APK、报告与截图。

## 2. 已完成改动清单

相对 SBR 仓库根目录，Kotlin 目录为 `native/app/src/main/kotlin/com/sbr/nativeapp/`。

- `native/app/build.gradle.kts` 与 `.github/workflows/native-compose.yml` 升到 native.2、versionCode 2，分支专用 CI 产物同步改名。未触发远端构建。
- `LightField.kt` 中的 LightField.paint 和 Modifier.sceneBackground 共用光斑和曲线参数。`Blur33.kt` 的 Frost33、Lens33 分离磨砂与折射。`Glass.kt` 的 SurfacePanel、polish 保留单圆角外轮廓，移除白线。无档直接实色。
- `Home.kt` 的 Screen、LinkCard、MapCard 保留原布局，底栏与页面内容分开。`Dock.kt` 的 Dock、DockMotion、Thumb 和 `TabTrack.kt` 的 grab、drag、nearest 处理横拖、回弹、吸附、RTL、点击和局部胶囊材质。
- `MainActivity.kt` 的 onCreate、Page.NODES、nodes 管理背景、导航和后台读取。`Details.kt` 的 Details、NodeList 加入配置与代理页入口、空态及只读列表。`Model.kt` 的 Config.visit、nodes、summarize 统一计数和过滤，`Storage.kt` 的 nodes 按需读本机文件。
- `native/app/src/test/kotlin/com/sbr/nativeapp/InteractionTest.kt` 增加 8 项测试。`native/README.md`、`native/REPORT.md`、`HANDOFF.md` 说明构建、验证与后续边界。截图、CSV 及复核脚本只在交付包的 evidence 中。

## 3. 已运行验证与真实结果

- `./gradlew --offline -p native :app:clean :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` 构建成功，17/17 测试通过，Lint 0 错误、15 警告。AGP 提示 37.2 超出其测试范围。缺少 strip 工具时直接保留已有 .so，已逐项核对 APK 内库及资产与上批相同。
- `apksigner verify --verbose` 通过 v2，`zipalign -c -P 16 4` 通过，`aapt dump badging` 确认 com.sbr.box.native、native.2 和 arm64-v8a。第一批同签名 APK 覆盖安装成功。
- Android 15 验证三档、深浅色、六色切换、胶囊拖动中间帧、相邻和跨格、点按、系统返回、取消文件选择、临时模拟配置导入及滚动到第 20 项。前几次按固定次数滑动仅到第 18 项，等列表稳定后已核对末项。
- 图形负载下遇过 `Input dispatching timed out ... Waited 5022ms for FocusEvent(hasFocus=true)`，发生在早期调试包冷启动与 Gradle 并行期间。过滤了被弹窗遮挡的截图。不得把软件渲染帧耗当作真机表现。
- 最终 APK 已核对纯直连空态、已导入配置恢复、胶囊取消与三轮往返滑动。Android 12 上极致和标准主体一致，降级提示和无档拖动已验证。50 个校准场景见随包 evidence/checks.csv。

## 4. 未完成事项与下一步第一条指令

1. 接手先执行 `git status --short --branch && git log -2 --oneline`，确认在 native-compose。若使用 ZIP，按 native/README.md 选增量补丁、完整补丁或 bundle 之一。覆盖测试包用同证书，构建所需三库可以从同批 APK 提取。
2. 在与第一批相同的 arm64 真机用相同配置比较极致滑动、快速反向拖动、暗色连接卡和 30/120 秒的 PSS。可用 `python3 native/tools/compare.py native --runs 5 --cycles 6 --tag native2`。记录机型、刷新率、内核与版本，不上传用户配置。
3. 后续另行确定节点操作及其余业务功能。本批节点只读，尚未做节点编辑、切换、测速或订阅更新。API 26–30 软件降级与真实线路仍待设备验证。

## 5. 关键约束与已排雷结论

- 原工作区分支 native-compose，第一批基点 b6bf66d，main 仍为 4b1e646。不要修改现版或内核，不取用第三方客户端代码素材，不提交节点、私有配置、签名材料，不擅自推送。
- 保留 25 dp 卡片、34 dp 底栏、16 dp 页边和 14 dp 卡间距。不要在玻璃面上恢复白描边或嵌套卡片壳。禁止把整个窗口、列表、地图、波形、文本作为常驻采样源。
- API 33 起的模糊库调用封装在 Blur33.kt。胶囊位移使用逻辑槽，导航只在释放或点击发生，保持 Dock 跨页存活。调试机上的 PSS 和 Graphics 分开看，不能承诺延续真机首批 130–142 MB。
