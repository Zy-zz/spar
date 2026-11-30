import CoreLocation
import MapLibre
import SwiftUI
import UIKit

struct LedgerMapCamera: Equatable {
    var point: LedgerPoint
    var zoom: Double
    var bearing: Double = 0
}

struct LedgerMapDot: Equatable, Identifiable {
    var id: String
    var point: LedgerPoint
    var label = ""
    var current = false
    var selected = false
}

private extension LedgerPoint {
    var coordinate: CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: lat, longitude: lng) }
}

struct LedgerMapScreen: View {
    let records: [LedgerRecord]
    let focus: LedgerPoint?
    @Binding var savedCamera: LedgerMapCamera?
    let back: () -> Void
    let filters: () -> Void
    let openGroup: ([String]) -> Void
    @StateObject private var locator = LedgerLocator()
    @State private var selected: String?
    @State private var zoomStep: (id: UUID, delta: Double)?

    private static func groupKey(for point: LedgerPoint) -> String {
        "\(Int((point.lat * 10_000).rounded()))|\(Int((point.lng * 10_000).rounded()))"
    }

    private var groups: [String: [LedgerRecord]] {
        Dictionary(grouping: records.filter { $0.point != nil }) { record in
            guard let point = record.point else { return "" }
            return Self.groupKey(for: point)
        }
    }
    private var dots: [LedgerMapDot] {
        let active = selected.flatMap { groups[$0] != nil ? $0 : nil }
        return groups.keys.sorted().compactMap { id in
            guard let group = groups[id], let point = group.first?.point else { return nil }
            return LedgerMapDot(id: id, point: point, label: "\(group.count)", selected: active == id)
        } + (locator.point.map { [LedgerMapDot(id: "user", point: $0, current: true)] } ?? [])
    }

    var body: some View {
        ZStack {
            LedgerMapSurface(dots: dots, focus: locator.point ?? focus, camera: savedCamera,
                zoomStep: zoomStep, onCamera: { savedCamera = $0 },
                marker: { selected = groups[$0] != nil ? $0 : nil })
                .ignoresSafeArea(edges: .top)
                .onAppear {
                    if selected == nil, let focus {
                        let key = Self.groupKey(for: focus)
                        if groups[key] != nil { selected = key }
                    }
                }
                .onChange(of: focus) { _, next in
                    if let next {
                        let key = Self.groupKey(for: next)
                        selected = groups[key] != nil ? key : nil
                    } else {
                        selected = nil
                    }
                }
            VStack(spacing: Space.s) {
                HStack {
                    LedgerIcon(symbol: "chevron.left", label: "返回记录", size: 15, style: .floating, action: back)
                    Spacer()
                    LedgerIcon(symbol: "line.3.horizontal.decrease", label: "筛选", size: 15, style: .floating, action: filters)
                }.padding(.horizontal, Space.s)
                Spacer()
                if let error = locator.warning {
                    ErrorText(error).padding(.horizontal, Space.m).padding(.vertical, Space.s)
                        .background(Capsule().fill(LedgerInk.card)).ledgerFloat()
                }
                HStack(alignment: .bottom, spacing: Space.s) {
                    if let selected, let group = groups[selected], let record = group.first {
                        Button {
                            openGroup(group.map(\.id))
                            self.selected = nil
                        } label: {
                            HStack(spacing: Space.m) {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(group.count == 1 ? record.title : (record.place.isEmpty ? "地图标记" : record.place))
                                        .font(LedgerType.headline).lineLimit(1)
                                    Text(group.count == 1 ? [LedgerDay.title(record.day), record.place].filter { !$0.isEmpty }.joined(separator: " · ")
                                        : "\(group.count) 条记录")
                                        .font(LedgerType.caption).foregroundStyle(LedgerInk.muted).lineLimit(1)
                                }
                                Spacer(minLength: 0)
                                Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold)).foregroundStyle(LedgerInk.faint)
                            }
                            .padding(.horizontal, Space.l).padding(.vertical, Space.m)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .ledgerCard().ledgerFloat()
                        }
                        .buttonStyle(LedgerPress())
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                    } else {
                        Spacer()
                    }
                    VStack(spacing: Space.s) {
                        VStack(spacing: 0) {
                            Button { zoomStep = (UUID(), 1) } label: {
                                Image(systemName: "plus").font(.system(size: 14, weight: .semibold))
                                    .frame(width: 36, height: 36).contentShape(Rectangle())
                            }.buttonStyle(.plain).accessibilityLabel("放大地图")
                            Hairline().frame(width: 36)
                            Button { zoomStep = (UUID(), -1) } label: {
                                Image(systemName: "minus").font(.system(size: 14, weight: .semibold))
                                    .frame(width: 36, height: 36).contentShape(Rectangle())
                            }.buttonStyle(.plain).accessibilityLabel("缩小地图")
                        }
                        .foregroundStyle(LedgerInk.ink)
                        .background(LedgerInk.card, in: Capsule())
                        .overlay(Capsule().strokeBorder(LedgerInk.rule, lineWidth: 1))
                        .ledgerFloat()
                        LedgerIcon(symbol: locator.point == nil ? "location" : "location.fill", label: "获取当前位置", size: 15,
                            tint: locator.point == nil ? LedgerInk.ink : LedgerInk.accent, style: .floating, action: locator.locate)
                    }
                }
                .padding(.horizontal, Space.m).padding(.bottom, Space.xxl)
                .animation(.spring(response: 0.3, dampingFraction: 0.9), value: selected)
            }
        }
    }
}

struct LedgerMapSurface: View {
    let dots: [LedgerMapDot]
    let focus: LedgerPoint?
    var camera: LedgerMapCamera?
    var zoomStep: (id: UUID, delta: Double)?
    var onCamera: (LedgerMapCamera) -> Void = { _ in }
    var marker: (String) -> Void = { _ in }
    var pick: ((LedgerPoint) -> Void)?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var scale = MapScale(meters: 0, width: 0)

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            LedgerInk.field
            NativeLedgerMap(dots: dots, focus: focus, camera: camera, zoomStep: zoomStep, dark: scheme == .dark, reduceMotion: reduceMotion,
                onCamera: onCamera, onScale: { scale = $0 }, marker: marker, pick: pick)
            if scale.meters > 0, pick == nil {
                VStack(alignment: .leading, spacing: 2) {
                    Text(scale.meters < 1000 ? "\(scale.meters) 米" : "\(scale.meters / 1000) 公里")
                        .font(.system(size: 10, weight: .medium)).monospacedDigit().contentTransition(.numericText())
                        .foregroundStyle(LedgerInk.muted)
                    Rectangle().fill(LedgerInk.ink.opacity(0.7)).frame(width: scale.width, height: 1.5)
                }.animation(reduceMotion ? nil : .easeOut(duration: 0.16), value: scale.meters)
                    .padding(.leading, 12).padding(.bottom, 25).allowsHitTesting(false)
            }
            HStack(spacing: 4) {
                Link("OpenFreeMap", destination: URL(string: "https://openfreemap.org/")!)
                Link("© OpenMapTiles", destination: URL(string: "https://openmaptiles.org/")!)
                Link("© OpenStreetMap", destination: URL(string: "https://www.openstreetmap.org/copyright")!)
            }
            .font(.system(size: 9)).tint(LedgerInk.muted).padding(.horizontal, 4).padding(.vertical, 2)
            .background(LedgerInk.paper.opacity(0.85)).frame(maxWidth: .infinity, alignment: .trailing)
            .padding(.trailing, 3).padding(.bottom, 2)
        }
    }
}

private struct MapScale: Equatable {
    var meters: Int
    var width: CGFloat
}

private final class LedgerAnnotation: MLNPointAnnotation {
    let marker: LedgerMapDot
    weak var annotationView: MLNAnnotationView?
    init(_ marker: LedgerMapDot) {
        self.marker = marker
        super.init()
        coordinate = marker.point.coordinate
        title = marker.current ? "当前位置" : marker.label
    }
    required init?(coder: NSCoder) { nil }
}

private struct NativeLedgerMap: UIViewRepresentable {
    let dots: [LedgerMapDot]
    let focus: LedgerPoint?
    let camera: LedgerMapCamera?
    let zoomStep: (id: UUID, delta: Double)?
    let dark: Bool
    let reduceMotion: Bool
    let onCamera: (LedgerMapCamera) -> Void
    let onScale: (MapScale) -> Void
    let marker: (String) -> Void
    let pick: ((LedgerPoint) -> Void)?

    var style: URL { URL(string: "https://tiles.openfreemap.org/styles/\(dark ? "dark" : "positron")")! }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> MLNMapView {
        let map = MLNMapView(frame: .zero, styleURL: style)
        let initial = camera ?? LedgerMapCamera(point: focus ?? dots.first?.point ?? LedgerPoint(lat: 31.2228, lng: 121.4456), zoom: 12.6)
        map.setCenter(initial.point.coordinate, zoomLevel: initial.zoom, direction: initial.bearing, animated: false)
        map.isZoomEnabled = true
        map.isScrollEnabled = true
        map.isRotateEnabled = true
        map.isPitchEnabled = true
        map.logoView.isHidden = true
        map.attributionButton.isHidden = true
        map.compassView.isHidden = true
        map.showsScale = false
        map.delegate = context.coordinator
        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tap(_:)))
        tap.cancelsTouchesInView = false
        map.gestureRecognizers?.compactMap { $0 as? UITapGestureRecognizer }
            .filter { $0.numberOfTapsRequired > 1 }.forEach { tap.require(toFail: $0) }
        map.addGestureRecognizer(tap)
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        if map.styleURL != style { map.styleURL = style }
        if coordinator.dots != dots {
            // Diff by id so unchanged markers don't flicker when e.g. the user location updates.
            let next = Dictionary(dots.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            let existing = (map.annotations ?? []).compactMap { $0 as? LedgerAnnotation }
            let stale = existing.filter { next[$0.marker.id] != $0.marker }
            let kept = Set(existing.filter { next[$0.marker.id] == $0.marker }.map(\.marker.id))
            coordinator.dots = dots
            if !stale.isEmpty { map.removeAnnotations(stale) }
            let added = next.values.filter { !kept.contains($0.id) }.map(LedgerAnnotation.init)
            if !added.isEmpty { map.addAnnotations(added) }
        }
        let hasSelection = dots.contains(where: \.selected)
        for ann in (map.annotations ?? []).compactMap({ $0 as? LedgerAnnotation }) {
            guard let view = ann.annotationView else { continue }
            view.alpha = (!ann.marker.current && !ann.marker.selected && hasSelection) ? 0.68 : 1.0
            view.layer.zPosition = ann.marker.selected ? 10 : (ann.marker.current ? 5 : 1)
        }
        if coordinator.focus != focus {
            coordinator.focus = focus
            if let focus { map.setCenter(focus.coordinate, zoomLevel: 15, animated: !reduceMotion) }
        }
        if let step = zoomStep, coordinator.lastZoomID != step.id {
            coordinator.lastZoomID = step.id
            let targetZoom = max(2, min(20, map.zoomLevel + step.delta))
            map.setZoomLevel(targetZoom, animated: !reduceMotion)
        }
    }

    final class Coordinator: NSObject, MLNMapViewDelegate {
        var parent: NativeLedgerMap
        var focus: LedgerPoint?
        var dots: [LedgerMapDot] = []
        var lastZoomID: UUID?
        private var lastScale: MapScale?

        init(_ parent: NativeLedgerMap) { self.parent = parent }

        @objc func tap(_ recognizer: UITapGestureRecognizer) {
            guard let map = recognizer.view as? MLNMapView, recognizer.state == .ended else { return }
            let location = recognizer.location(in: map)
            if parent.pick != nil {
                let point = map.convert(location, toCoordinateFrom: map)
                guard CLLocationCoordinate2DIsValid(point) else { return }
                parent.pick?(LedgerPoint(lat: point.latitude, lng: point.longitude))
                return
            }
            var hit = map.hitTest(location, with: nil)
            while let view = hit, view !== map {
                if view is MLNAnnotationView { return }
                hit = view.superview
            }
            for ann in (map.annotations ?? []).compactMap({ $0 as? LedgerAnnotation }) where !ann.marker.current {
                guard let view = ann.annotationView, view.window != nil else { continue }
                let p = view.convert(CGPoint(x: view.bounds.midX, y: view.bounds.midY), to: map)
                let radius: CGFloat = ann.marker.selected ? 30 : 22
                if hypot(p.x - location.x, p.y - location.y) <= radius { return }
            }
            parent.marker("")
        }

        func mapView(_ mapView: MLNMapView, viewFor annotation: MLNAnnotation) -> MLNAnnotationView? {
            guard let ledgerAnnotation = annotation as? LedgerAnnotation else { return nil }
            let dot = ledgerAnnotation.marker
            let traits = mapView.traitCollection
            if dot.current {
                let width: CGFloat = 16
                let view = MLNAnnotationView(reuseIdentifier: nil)
                view.frame = CGRect(x: 0, y: 0, width: width, height: width)
                view.backgroundColor = UIColor(LedgerInk.ink).resolvedColor(with: traits)
                view.layer.cornerRadius = width / 2
                view.layer.borderWidth = 2.5
                view.layer.borderColor = UIColor(LedgerInk.card).resolvedColor(with: traits).cgColor
                view.layer.zPosition = 5
                view.accessibilityLabel = "当前位置"
                ledgerAnnotation.annotationView = view
                return view
            }
            let single = dot.label == "1" || dot.label.isEmpty || dot.label == "·"
            let hasSelection = parent.dots.contains(where: \.selected)
            let haloColor = UIColor(LedgerInk.card).resolvedColor(with: traits)
            let view = MLNAnnotationView(reuseIdentifier: nil)
            if dot.selected {
                let width: CGFloat = single ? 54 : 58
                let badge: CGFloat = single ? 38 : 42
                let pawSize: CGFloat = single ? 24 : 28
                let badgeColor = UIColor(LedgerInk.pawSelected).resolvedColor(with: traits)
                view.frame = CGRect(x: 0, y: 0, width: width, height: width)
                let imageView = UIImageView(image: renderSelectedCatPawImage(
                    canvasSize: width, badgeDiameter: badge, pawSize: pawSize,
                    badgeFill: badgeColor, pawFill: haloColor, auraAlpha: parent.dark ? 0.28 : 0.22))
                imageView.frame = view.bounds
                view.addSubview(imageView)
                view.layer.zPosition = 10
                view.layer.shadowColor = UIColor.black.cgColor
                view.layer.shadowOpacity = 0.28
                view.layer.shadowRadius = 6
                view.layer.shadowOffset = CGSize(width: 0, height: 3)
                if !single {
                    let label = UILabel(frame: CGRect(x: 0, y: (width - pawSize) / 2 + pawSize * 0.45, width: width, height: pawSize * 0.42))
                    label.text = dot.label
                    label.textColor = badgeColor
                    label.textAlignment = .center
                    label.font = .monospacedDigitSystemFont(ofSize: 9.5, weight: .bold)
                    view.addSubview(label)
                }
            } else {
                let width: CGFloat = single ? 28 : 34
                let pawColor = UIColor(LedgerInk.paw).resolvedColor(with: traits)
                view.frame = CGRect(x: 0, y: 0, width: width, height: width)
                let imageView = UIImageView(image: renderCatPawImage(size: width, fill: pawColor, halo: haloColor))
                imageView.frame = view.bounds
                view.addSubview(imageView)
                view.layer.zPosition = 1
                view.alpha = hasSelection ? 0.68 : 1.0
                view.layer.shadowColor = UIColor.black.cgColor
                view.layer.shadowOpacity = 0.16
                view.layer.shadowRadius = 3
                view.layer.shadowOffset = CGSize(width: 0, height: 1.5)
                if !single {
                    let label = UILabel(frame: CGRect(x: 0, y: width * 0.45, width: width, height: width * 0.42))
                    label.text = dot.label
                    label.textColor = haloColor
                    label.textAlignment = .center
                    label.font = .monospacedDigitSystemFont(ofSize: 10.5, weight: .bold)
                    view.addSubview(label)
                }
            }
            view.accessibilityLabel = "\(dot.label.isEmpty ? "1" : dot.label) 条记录"
            ledgerAnnotation.annotationView = view
            return view
        }

        func mapView(_ mapView: MLNMapView, didSelect annotation: MLNAnnotation) {
            guard let dot = (annotation as? LedgerAnnotation)?.marker, !dot.current else { return }
            parent.marker(dot.id)
            mapView.deselectAnnotation(annotation, animated: false)
        }

        func mapViewRegionIsChanging(_ mapView: MLNMapView) { updateScale(mapView) }
        func mapView(_ mapView: MLNMapView, regionDidChangeAnimated animated: Bool) {
            updateScale(mapView)
            let point = mapView.centerCoordinate
            let camera = LedgerMapCamera(point: LedgerPoint(lat: point.latitude, lng: point.longitude),
                zoom: mapView.zoomLevel, bearing: mapView.direction)
            DispatchQueue.main.async { [weak self] in self?.parent.onCamera(camera) }
        }
        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) { updateScale(mapView) }

        private func updateScale(_ view: MLNMapView) {
            let metersPerPoint = view.metersPerPoint(atLatitude: view.centerCoordinate.latitude)
            let ideal = 86 * metersPerPoint
            guard ideal > 0, ideal.isFinite else { return }
            let power = pow(10, floor(log10(ideal)))
            let distance = max(1, ([5.0, 2.0, 1.0].first { $0 * power <= ideal + 1e-9 } ?? 1) * power)
            let scale = MapScale(meters: Int(distance.rounded()), width: min(90, distance / metersPerPoint))
            guard scale != lastScale else { return }
            lastScale = scale
            DispatchQueue.main.async { [weak self] in self?.parent.onScale(scale) }
        }
    }
}

final class LedgerLocator: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published private(set) var point: LedgerPoint?
    @Published private(set) var warning: String?
    private let manager = CLLocationManager()
    private var waiting = false

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
    }
    func locate() {
        warning = nil
        waiting = true
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways: manager.requestLocation()
        default: warning = "可以在系统设置中允许定位"; waiting = false
        }
    }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if waiting, manager.authorizationStatus != .notDetermined { locate() }
    }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        waiting = false
        if let location = locations.last {
            point = LedgerPoint(lat: location.coordinate.latitude, lng: location.coordinate.longitude,
                accuracy: max(0, location.horizontalAccuracy), source: "device")
        }
    }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        waiting = false
        warning = "暂时未获取到当前位置"
    }
}

func ledgerPlaceName(_ point: LedgerPoint) async -> String {
    let location = CLLocation(latitude: point.lat, longitude: point.lng)
    guard let place = try? await CLGeocoder().reverseGeocodeLocation(location, preferredLocale: Locale(identifier: "zh_CN")).first
    else { return "" }
    return [place.name, place.thoroughfare, place.subLocality, place.locality].compactMap { $0 }.first ?? ""
}

private func drawCatPawPaths(in ctx: CGContext, size: CGFloat, strokeWidth: CGFloat, stroke: Bool) {
    let s = size / 24
    let main = UIBezierPath()
    main.move(to: CGPoint(x: 12 * s, y: 11.2 * s))
    main.addCurve(to: CGPoint(x: 18.6 * s, y: 17.7 * s),
        controlPoint1: CGPoint(x: 15.8 * s, y: 11.2 * s), controlPoint2: CGPoint(x: 18.8 * s, y: 14.2 * s))
    main.addCurve(to: CGPoint(x: 13.7 * s, y: 20.6 * s),
        controlPoint1: CGPoint(x: 18.4 * s, y: 20.2 * s), controlPoint2: CGPoint(x: 15.8 * s, y: 21.2 * s))
    main.addCurve(to: CGPoint(x: 10.3 * s, y: 20.6 * s),
        controlPoint1: CGPoint(x: 12.6 * s, y: 20.3 * s), controlPoint2: CGPoint(x: 11.4 * s, y: 20.3 * s))
    main.addCurve(to: CGPoint(x: 5.4 * s, y: 17.7 * s),
        controlPoint1: CGPoint(x: 8.2 * s, y: 21.2 * s), controlPoint2: CGPoint(x: 5.6 * s, y: 20.2 * s))
    main.addCurve(to: CGPoint(x: 12 * s, y: 11.2 * s),
        controlPoint1: CGPoint(x: 5.2 * s, y: 14.2 * s), controlPoint2: CGPoint(x: 8.2 * s, y: 11.2 * s))
    main.close()
    let toes: [(CGFloat, CGFloat, CGFloat)] = [
        (5.2, 10.2, -24), (9.4, 6.7, -9), (14.6, 6.7, 9), (18.8, 10.2, 24)
    ]
    main.lineWidth = strokeWidth
    main.lineJoinStyle = .round
    if stroke { main.stroke() }
    main.fill()
    for (cx, cy, deg) in toes {
        ctx.saveGState()
        ctx.translateBy(x: cx * s, y: cy * s)
        ctx.rotate(by: deg * .pi / 180)
        let oval = UIBezierPath(ovalIn: CGRect(x: -2.15 * s, y: -2.85 * s, width: 4.3 * s, height: 5.7 * s))
        oval.lineWidth = strokeWidth
        oval.lineJoinStyle = .round
        if stroke { oval.stroke() }
        oval.fill()
        ctx.restoreGState()
    }
}

private func renderCatPawImage(size: CGFloat, fill: UIColor, halo: UIColor) -> UIImage {
    UIGraphicsImageRenderer(size: CGSize(width: size, height: size)).image { renderer in
        let ctx = renderer.cgContext
        halo.setStroke()
        halo.setFill()
        drawCatPawPaths(in: ctx, size: size, strokeWidth: 2.8, stroke: true)
        fill.setFill()
        drawCatPawPaths(in: ctx, size: size, strokeWidth: 2.8, stroke: false)
    }
}

private func renderSelectedCatPawImage(canvasSize: CGFloat, badgeDiameter: CGFloat, pawSize: CGFloat, badgeFill: UIColor, pawFill: UIColor, auraAlpha: CGFloat) -> UIImage {
    UIGraphicsImageRenderer(size: CGSize(width: canvasSize, height: canvasSize)).image { renderer in
        let ctx = renderer.cgContext
        let center = canvasSize / 2
        let auraRadius = (canvasSize - 2) / 2
        badgeFill.withAlphaComponent(auraAlpha).setFill()
        UIBezierPath(ovalIn: CGRect(x: center - auraRadius, y: center - auraRadius, width: auraRadius * 2, height: auraRadius * 2)).fill()

        let badgeRect = CGRect(x: center - badgeDiameter / 2, y: center - badgeDiameter / 2, width: badgeDiameter, height: badgeDiameter)
        let badgePath = UIBezierPath(ovalIn: badgeRect)
        badgeFill.setFill()
        badgePath.fill()
        pawFill.setStroke()
        badgePath.lineWidth = 2.5
        badgePath.stroke()

        ctx.saveGState()
        ctx.translateBy(x: (canvasSize - pawSize) / 2, y: (canvasSize - pawSize) / 2)
        pawFill.setFill()
        drawCatPawPaths(in: ctx, size: pawSize, strokeWidth: 0, stroke: false)
        ctx.restoreGState()
    }
}
