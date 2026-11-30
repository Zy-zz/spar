# Spår · 0.1

双端原生实现。运行后从记录列表开始，可离线新增、编辑、删除或撤销。时间尺、地图和品类筛选读同一本账。地图点和地名各自可选，新增采用可上拉展开的半屏。

## 本地运行

- **Android**　打开 `android/`，使用 JDK 17 和 Android SDK 35 构建。`cd android && ./gradlew :app:assembleDebug` 生成调试包，支持 Android 9 及以上。
- **iOS**　用完整 Xcode 打开 `ios/Spar.xcodeproj`，运行 `Spar` scheme，最低 iOS 17。装到手机时在 Signing & Capabilities 选择自己的 Team。工程可从 `ios/project.yml` 重新生成。
- **中继**　从项目根目录运行 `python3 relay/relay.py --db .build/ledger.sqlite3`。同一中继供任意两个平台组合使用。

本机联调时 Android 模拟器可执行 `adb reverse tcp:8765 tcp:8765`，随后两端都填 `http://127.0.0.1:8765`。此地址适用于调试包。真机共用一个可达的 HTTPS 地址，反向代理把请求转发到中继的 `127.0.0.1:8765`。已写过记录的一台生成二维码，空白设备扫码或粘贴邀请。两边核对六位数字并确认后开始同步。

## 设计

视觉规范见 [DESIGN.md](DESIGN.md)。双端 token 分别位于 `ios/Spar/Theme.swift` 与 `android/app/src/main/java/app/spar/Theme.kt`，界面代码只引用 token。

## 数据与交互

- 记录、品类、待同步操作、冲突草稿和游标一起写入本机原子加密文件。密钥由 Keychain 或 Android Keystore 保护。中继使用 SQLite 存密文、设备资格、版本和游标。这个实现适合先试用两设备账本。
- 配对通过二维码传递一次性秘密和发起方的临时公钥。两端用 P-256 ECDH 和 HKDF-SHA256 导出密钥，双边确认后才释放加密的账本密钥。记录用 AES-GCM 加密并绑定账本、记录、设备、操作 ID 与版本。中继按预期版本接收写入，同条冲突保留草稿供用户选择。
- 右滑时间尺时跟随手指移动，松手使用带阻尼的回弹吸附。快速拨动会多走几格。日期快捷入口是两项系统菜单。地图和列表使用约 220 毫秒淡入淡出，保留各自位置。地图刻度按当前相机比例实时重算，标注变化时做短过渡。
- 底图用 MapLibre Native 和 OpenFreeMap 的 OpenStreetMap 矢量瓦片。仅在定位或选点时请求相应系统服务。地名建议需要系统地理编码有可用结果，也可以直接填写。 [MapLibre iOS](https://maplibre.org/maplibre-native/ios/latest/documentation/maplibre-native-for-ios/gettingstarted/) · [MapLibre Android](https://maplibre.org/maplibre-native/android/examples/getting-started/) · [OpenFreeMap](https://openfreemap.org/quick_start/)

## 验证

`python3 -m unittest discover -s relay -v` 验证邀请的期限、两设备限制、双方确认、并发写入冲突以及重试去重。

创建 `.build` 后，执行 `swiftc -swift-version 5 -D DEBUG ios/Sources/LedgerCore/*.swift checks/AppleCoreCheck.swift -o .build/apple-core-check`，再运行 `.build/apple-core-check` 验证 Swift 数据模型和密文认证。传入本地中继 URL 和已有测试目录时，可以生成一次联调邀请，并检查另一端写回的测试记录。

这一版使用前台同步。后台唤醒、换机后的密钥轮换、公网中继和独立安全评审仍待完成。iOS 的安装及真机动效需要完整 Xcode 验证。
