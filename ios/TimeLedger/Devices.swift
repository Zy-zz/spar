import AVFoundation
import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

@MainActor
struct LedgerDeviceSheet: View {
    @ObservedObject var store: LedgerStore
    let close: () -> Void
    @State private var endpoint = ""
    @State private var inviteText = ""
    @State private var manual = false
    @State private var scan = false
    @State private var failure: String?
    private var name: String { String(UIDevice.current.name.prefix(64)) }

    var body: some View {
        VStack(spacing: 0) {
            LedgerSheetHeader(title: "设备", actionLabel: "同步", close: close, action: { Task { await store.sync() } })
            ScrollView {
                VStack(alignment: .leading, spacing: 11) {
                    Text(store.status).font(.footnote).foregroundStyle(LedgerInk.accent)
                    if let pair = store.state.pairing {
                        let remote = store.pairStatus
                        let host = pair.invite.owner == store.state.device
                        if host, remote?.guest == nil, let text = try? pair.invite.text() {
                            Text("用另一台设备扫描，邀请有效期 5 分钟").font(.subheadline)
                            if let image = makeQR(text) {
                                Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
                                    .frame(width: 178, height: 178).accessibilityLabel("设备邀请二维码")
                            }
                            Button("复制邀请") {
                                UIPasteboard.general.setItems([[UTTypePlainText: text]],
                                    options: [.localOnly: true, .expirationDate: Date(timeIntervalSince1970: Double(pair.invite.expires))])
                            }.font(.footnote).frame(minHeight: 44)
                        }
                        if let code = store.verificationCode {
                            Text((host ? remote?.guestName : remote?.ownerName) ?? "").font(.subheadline)
                            Text("\(code.prefix(3)) \(code.suffix(3))").font(.system(size: 33, weight: .semibold)).monospacedDigit()
                            Text("两台设备的核对码一致时，分别确认。").font(.footnote).foregroundStyle(LedgerInk.muted)
                            let approved = host ? remote?.ownerOK == true : remote?.guestOK == true
                            Button(approved ? "等另一台确认" : "数字一致，确认") { request { try await store.approve() } }
                                .disabled(approved || store.busyPairing).frame(minHeight: 44)
                        }
                        Button("取消配对") { request { try await store.cancelPair() } }
                            .font(.footnote).frame(minHeight: 44).disabled(store.busyPairing)
                    } else if store.state.linked != true {
                        TextField("HTTPS 中继地址", text: $endpoint).keyboardType(.URL)
                            .textInputAutocapitalization(.never).autocorrectionDisabled().padding(10)
                            .background(LedgerInk.field, in: RoundedRectangle(cornerRadius: 9)).disabled(store.state.session != nil)
                        Button("生成配对码") { request { try await store.invite(endpoint: endpoint, name: name) } }
                            .disabled(store.busyPairing || endpoint.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty).frame(minHeight: 44)
                        if store.state.session == nil {
                            HStack(spacing: 18) {
                                Button("扫码加入") {
                                    Task {
                                        if await AVCaptureDevice.requestAccess(for: .video) { scan = true }
                                        else { failure = "可以在系统设置中允许相机" }
                                    }
                                }
                                Button("粘贴邀请") { manual.toggle() }
                            }.frame(minHeight: 44)
                            if manual {
                                TextField("邀请内容", text: $inviteText, axis: .vertical).lineLimit(2...4)
                                    .textInputAutocapitalization(.never).autocorrectionDisabled().padding(10)
                                    .background(LedgerInk.field, in: RoundedRectangle(cornerRadius: 9))
                                Button("加入") { request { try await store.join(inviteText, name: name) } }
                                    .frame(minHeight: 44).disabled(inviteText.isEmpty)
                            }
                        }
                    }
                    if let failure = failure ?? store.syncError { Text(failure).font(.footnote).foregroundStyle(.red) }
                }.frame(maxWidth: .infinity, alignment: .leading).padding(17)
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
    private let queue = DispatchQueue(label: "app.timeledger.camera", qos: .userInitiated)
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
