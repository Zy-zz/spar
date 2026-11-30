import AVFoundation
import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

@MainActor
struct LedgerDeviceSheet: View {
    @ObservedObject var store: LedgerStore
    let close: () -> Void
    @Environment(\.openURL) private var openURL
    @StateObject private var updater = SparUpdater()
    @State private var endpoint = ""
    @State private var inviteText = ""
    @State private var manual = false
    @State private var scan = false
    @State private var failure: String?
    private var name: String { String(UIDevice.current.name.prefix(64)) }

    var body: some View {
        VStack(spacing: 0) {
            LedgerSheetHeader(
                title: "设备与同步",
                actionLabel: store.state.session != nil ? "同步" : nil,
                close: close,
                action: store.state.session != nil ? { Task { await store.sync() } } : nil
            )
            ScrollView {
                VStack(alignment: .leading, spacing: Space.m) {
                    HStack(spacing: Space.s) {
                        Circle().fill(store.syncError != nil ? LedgerInk.seal
                            : store.status == "两端已同步" ? LedgerInk.accent : LedgerInk.faint).frame(width: 8, height: 8)
                        Text(store.status).font(LedgerType.callout.weight(.medium))
                        Spacer()
                        Text(name).font(LedgerType.caption).foregroundStyle(LedgerInk.faint).lineLimit(1)
                    }
                    .padding(.horizontal, Space.l).frame(minHeight: 50).ledgerCard()
                    if let pair = store.state.pairing {
                        let remote = store.pairStatus
                        let host = pair.invite.owner == store.state.device
                        VStack(alignment: .leading, spacing: Space.m) {
                            if host, remote?.guest == nil, let text = try? pair.invite.text() {
                                Text("配对邀请").ledgerLabel()
                                Text("用另一台设备扫描，邀请有效期 5 分钟").font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
                                if let image = makeQR(text) {
                                    Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
                                        .frame(width: 188, height: 188)
                                        .padding(Space.m)
                                        .background(Color.white, in: RoundedRectangle(cornerRadius: Radius.md, style: .continuous))
                                        .frame(maxWidth: .infinity)
                                        .accessibilityLabel("设备邀请二维码")
                                }
                                LedgerPill(title: "复制邀请", symbol: "doc.on.doc", prominent: false) {
                                    UIPasteboard.general.setItems([[UTTypePlainText: text]],
                                        options: [.localOnly: true, .expirationDate: Date(timeIntervalSince1970: Double(pair.invite.expires))])
                                }
                                .frame(maxWidth: .infinity)
                            }
                            if let code = store.verificationCode {
                                Text("核对码").ledgerLabel()
                                Text((host ? remote?.guestName : remote?.ownerName) ?? "").font(LedgerType.callout)
                                Text("\(code.prefix(3))  \(code.suffix(3))").font(.system(size: 40, weight: .semibold, design: .serif))
                                    .monospacedDigit().tracking(4).foregroundStyle(LedgerInk.accent)
                                Text("两台设备的核对码一致时，分别确认。").font(LedgerType.caption).foregroundStyle(LedgerInk.muted)
                                let approved = host ? remote?.ownerOK == true : remote?.guestOK == true
                                LedgerPill(title: approved ? "等另一台确认…" : "数字一致，确认", symbol: approved ? nil : "checkmark") {
                                    request { try await store.approve() }
                                }
                                .disabled(approved || store.busyPairing)
                            }
                            Button("取消配对") { request { try await store.cancelPair() } }
                                .font(LedgerType.callout).foregroundStyle(LedgerInk.seal)
                                .frame(minHeight: 44).disabled(store.busyPairing)
                        }
                        .padding(Space.l).frame(maxWidth: .infinity, alignment: .leading).ledgerCard()
                    } else if store.state.linked != true {
                        VStack(alignment: .leading, spacing: Space.m) {
                            Text("发起配对").ledgerLabel()
                            TextField("HTTPS 中继地址", text: $endpoint).keyboardType(.URL).font(LedgerType.callout)
                                .textInputAutocapitalization(.never).autocorrectionDisabled()
                                .padding(.horizontal, Space.m).frame(minHeight: 44)
                                .background(LedgerInk.field, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
                                .disabled(store.state.session != nil)
                            LedgerPill(title: "生成配对码", symbol: "qrcode") {
                                request { try await store.invite(endpoint: endpoint, name: name) }
                            }
                            .disabled(store.busyPairing || endpoint.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        }
                        .padding(Space.l).frame(maxWidth: .infinity, alignment: .leading).ledgerCard()
                        if store.state.session == nil {
                            VStack(alignment: .leading, spacing: Space.m) {
                                Text("加入另一台的账本").ledgerLabel()
                                HStack(spacing: Space.s) {
                                    LedgerPill(title: "扫码加入", symbol: "qrcode.viewfinder") {
                                        Task {
                                            if await AVCaptureDevice.requestAccess(for: .video) { scan = true }
                                            else { failure = "可以在系统设置中允许相机" }
                                        }
                                    }
                                    LedgerPill(title: "粘贴邀请", symbol: "doc.on.clipboard", prominent: false) { manual.toggle() }
                                }
                                if manual {
                                    TextField("邀请内容", text: $inviteText, axis: .vertical).lineLimit(2...4).font(LedgerType.caption)
                                        .textInputAutocapitalization(.never).autocorrectionDisabled().padding(Space.m)
                                        .background(LedgerInk.field, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
                                    LedgerPill(title: "加入") { request { try await store.join(inviteText, name: name) } }
                                        .disabled(inviteText.isEmpty)
                                }
                            }
                            .padding(Space.l).frame(maxWidth: .infinity, alignment: .leading).ledgerCard()
                        }
                    } else {
                        VStack(alignment: .leading, spacing: Space.s) {
                            Text("已连接").ledgerLabel()
                            Text("两台设备共享同一本加密账本，改动会自动同步。").font(LedgerType.callout)
                            if let endpoint = store.state.session?.endpoint {
                                Text(endpoint).font(LedgerType.mono).foregroundStyle(LedgerInk.muted)
                            }
                        }
                        .padding(Space.l).frame(maxWidth: .infinity, alignment: .leading).ledgerCard()
                    }
                    updateCard
                    if let failure = failure ?? store.syncError { ErrorText(failure) }
                }
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Space.l).padding(.bottom, Space.xl)
            }
        }
        .background(LedgerInk.paper.ignoresSafeArea())
        .onAppear { endpoint = store.state.session?.endpoint ?? endpoint }
        .task(id: store.state.pairing?.invite.invite) {
            while !Task.isCancelled && store.state.pairing != nil {
                do { try await store.pollPair(name: name) }
                catch is CancellationError { return }
                catch { failure = error.localizedDescription }
                try? await Task.sleep(for: .seconds(1.8))
            }
        }
        .sheet(isPresented: $scan) {
            VStack(spacing: 0) {
                LedgerSheetHeader(title: "扫码加入", cancel: "取消", close: { scan = false })
                QRScanner { value in
                    scan = false
                    if let value { request { try await store.join(value, name: name) } }
                    else { failure = "未找到可用的摄像头，可以粘贴邀请" }
                }
            }
        }
    }

    private func request(_ action: @escaping () async throws -> Void) {
        Task {
            failure = nil
            do { try await action() } catch { failure = error.localizedDescription }
        }
    }

    private var updateCard: some View {
        VStack(alignment: .leading, spacing: Space.s + 2) {
            HStack {
                Text("应用更新").ledgerLabel()
                Spacer()
                Text("v\(SparUpdater.currentVersion)").font(LedgerType.mono).foregroundStyle(LedgerInk.faint)
            }
            switch updater.state {
            case .idle:
                Text("直接从 GitHub Releases 检查最新版本。").font(LedgerType.caption).foregroundStyle(LedgerInk.muted)
                HStack(spacing: Space.s) {
                    LedgerPill(title: "检查更新", symbol: "arrow.clockwise", prominent: false) {
                        Task { await updater.check() }
                    }
                    Button("发布页") { openURL(SparUpdater.releasesURL) }
                        .font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
                        .frame(minHeight: 44).padding(.horizontal, Space.xs)
                }
            case .checking:
                Text("正在从 GitHub 获取最新版本信息…").font(LedgerType.caption).foregroundStyle(LedgerInk.muted)
                LedgerPill(title: "检查中…", prominent: false) {}
                    .disabled(true)
            case .upToDate(let release):
                Text("已是最新版本（v\(release.version)）").font(LedgerType.callout).foregroundStyle(LedgerInk.accent)
                HStack(spacing: Space.s) {
                    LedgerPill(title: "重新检查", symbol: "arrow.clockwise", prominent: false) {
                        Task { await updater.check() }
                    }
                    Button("发布页") { openURL(release.pageURL) }
                        .font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
                        .frame(minHeight: 44).padding(.horizontal, Space.xs)
                }
            case .noRelease:
                Text("GitHub 仓库暂无已发布版本").font(LedgerType.caption).foregroundStyle(LedgerInk.muted)
                HStack(spacing: Space.s) {
                    LedgerPill(title: "重新检查", symbol: "arrow.clockwise", prominent: false) {
                        Task { await updater.check() }
                    }
                    Button("发布页") { openURL(SparUpdater.releasesURL) }
                        .font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
                        .frame(minHeight: 44).padding(.horizontal, Space.xs)
                }
            case .available(let release):
                let sizeLabel = SparUpdater.formatSize(release.ipaSize)
                Text(sizeLabel.isEmpty ? "发现新版本 v\(release.version)" : "发现新版本 v\(release.version) · \(sizeLabel)")
                    .font(LedgerType.callout).foregroundStyle(LedgerInk.accent)
                if !release.notes.isEmpty {
                    Text(release.notes).font(LedgerType.caption).foregroundStyle(LedgerInk.muted).lineLimit(4)
                }
                HStack(spacing: Space.s) {
                    LedgerPill(title: "前往 GitHub 下载", symbol: "arrow.up.right") {
                        openURL(release.pageURL)
                    }
                    LedgerPill(title: "重查", prominent: false) {
                        Task { await updater.check() }
                    }
                }
                Text("iOS 受系统签名限制，下载 .ipa 后通过 AltStore、Sideloadly 或 TestFlight 安装更新。")
                    .font(LedgerType.caption).foregroundStyle(LedgerInk.faint)
            case .failed(let message):
                ErrorText(message)
                HStack(spacing: Space.s) {
                    LedgerPill(title: "重试", symbol: "arrow.clockwise", prominent: false) {
                        Task { await updater.check() }
                    }
                    Button("发布页") { openURL(SparUpdater.releasesURL) }
                        .font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
                        .frame(minHeight: 44).padding(.horizontal, Space.xs)
                }
            }
        }
        .padding(Space.l).frame(maxWidth: .infinity, alignment: .leading).ledgerCard()
    }
}

private let UTTypePlainText = "public.utf8-plain-text"

private func makeQR(_ value: String) -> UIImage? {
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(value.utf8)
    guard let code = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: 7, y: 7)) else { return nil }
    let padded = code.composited(over: CIImage(color: .white)).cropped(to: code.extent.insetBy(dx: -24, dy: -24))
    return CIContext().createCGImage(padded, from: padded.extent).map { UIImage(cgImage: $0) }
}

private struct QRScanner: UIViewControllerRepresentable {
    let scanned: (String?) -> Void
    func makeUIViewController(context: Context) -> ScannerController { ScannerController(scanned: scanned) }
    func updateUIViewController(_ controller: ScannerController, context: Context) {}
}

private final class ScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    private let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "app.spar.camera", qos: .userInitiated)
    private let scanned: (String?) -> Void
    private var preview: AVCaptureVideoPreviewLayer?
    private var finished = false

    init(scanned: @escaping (String?) -> Void) {
        self.scanned = scanned
        super.init(nibName: nil, bundle: nil)
    }
    required init?(coder: NSCoder) { nil }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        let output = AVCaptureMetadataOutput()
        guard let camera = AVCaptureDevice.default(for: .video), let input = try? AVCaptureDeviceInput(device: camera),
              session.canAddInput(input), session.canAddOutput(output) else {
            DispatchQueue.main.async { [weak self] in self?.scanned(nil) }
            return
        }
        session.addInput(input)
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]
        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        preview = layer
        view.layer.addSublayer(layer)
        queue.async { [session] in session.startRunning() }
    }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview?.frame = view.bounds
    }
    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        queue.async { [session] in if session.isRunning { session.stopRunning() } }
    }
    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard !finished, let value = (metadataObjects.first as? AVMetadataMachineReadableCodeObject)?.stringValue else { return }
        finished = true
        scanned(value)
    }
}
