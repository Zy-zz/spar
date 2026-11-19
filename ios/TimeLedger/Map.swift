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

    private var groups: [String: [LedgerRecord]] {
        Dictionary(grouping: records.filter { $0.point != nil }) { record in
            guard let point = record.point else { return "" }
            return "\(Int((point.lat * 10_000).rounded()))|\(Int((point.lng * 10_000).rounded()))"
        }
    }
    private var dots: [LedgerMapDot] {
        groups.keys.sorted().compactMap { id in
            guard let group = groups[id], let point = group.first?.point else { return nil }
            return LedgerMapDot(id: id, point: point, label: "\(group.count)")
        } + (locator.point.map { [LedgerMapDot(id: "user", point: $0, current: true)] } ?? [])
    }

    var body: some View {
        ZStack {
            LedgerMapSurface(dots: dots, focus: locator.point ?? focus, camera: savedCamera, onCamera: { savedCamera = $0 },
                marker: { if groups[$0] != nil { selected = $0 } })
                .ignoresSafeArea(edges: .top)
            VStack {
                HStack {
                    LedgerIcon(symbol: "chevron.left", label: "返回记录", size: 21, action: back)
                    Spacer()
                    LedgerIcon(symbol: "ellipsis", label: "更多", size: 23, action: filters)
                }.padding(.horizontal, 8)
                Spacer()
                if let error = locator.warning {
                    Text(error).font(.footnote).padding(7).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 8))
                }
                HStack(alignment: .bottom) {
                    if let selected, let group = groups[selected], let record = group.first {
                        Button {
                            openGroup(group.map(\.id))
                            self.selected = nil
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(group.count == 1 ? record.title : (record.place.isEmpty ? "地图标记" : record.place))
                                    .font(.subheadline.weight(.semibold))
                                Text(group.count == 1 ? record.place : "\(group.count) 条记录")
                                    .font(.caption).foregroundStyle(LedgerInk.muted)
                            }.padding(11)
                        }.buttonStyle(.plain).background(LedgerInk.paper, in: RoundedRectangle(cornerRadius: 12))
                    }
                    Spacer()
                    LedgerIcon(symbol: "location", label: "获取当前位置", size: 22,
                        tint: locator.point == nil ? LedgerInk.ink : LedgerInk.accent, action: locator.locate)
                }.padding(.horizontal, 14).padding(.bottom, 33)
            }.shadow(color: LedgerInk.paper.opacity(0.88), radius: 3)
        }
    }
}

struct LedgerMapSurface: View {
    let dots: [LedgerMapDot]
    let focus: LedgerPoint?
    var camera: LedgerMapCamera?
    var onCamera: (LedgerMapCamera) -> Void = { _ in }
    var marker: (String) -> Void = { _ in }
    var pick: ((LedgerPoint) -> Void)?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var scale = MapScale(meters: 0, width: 0)

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            LedgerInk.field
            NativeLedgerMap(dots: dots, focus: focus, camera: camera, dark: scheme == .dark, reduceMotion: reduceMotion,
                onCamera: onCamera, onScale: { scale = $0 }, marker: marker, pick: pick)
            if scale.meters > 0, pick == nil {
                VStack(alignment: .leading, spacing: 2) {
                    Text(scale.meters < 1000 ? "\(scale.meters) 米" : "\(scale.meters / 1000) 公里")
                        .font(.system(size: 10)).monospacedDigit().contentTransition(.numericText())
                        .padding(.horizontal, 2).background(LedgerInk.paper.opacity(0.85))
                    Rectangle().fill(LedgerInk.ink).frame(width: scale.width, height: 1)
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
        let initial = camera ?? LedgerMapCamera(point: focus ?? dots.first?.point ?? LedgerPoint(lat: 31.2228, lng: 121.4456), zoom: 13.6)
        map.setCenter(initial.point.coordinate, zoomLevel: initial.zoom, direction: initial.bearing, animated: false)
        map.logoView.isHidden = true
        map.attributionButton.isHidden = true
        map.compassView.isHidden = true
        map.showsScale = false
        map.delegate = context.coordinator
        if pick != nil {
            let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tap(_:)))
            map.gestureRecognizers?.compactMap { $0 as? UITapGestureRecognizer }
                .filter { $0.numberOfTapsRequired > 1 }.forEach { tap.require(toFail: $0) }
            map.addGestureRecognizer(tap)
        }
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        if map.styleURL != style { map.styleURL = style }
        if coordinator.dots != dots {
            coordinator.dots = dots
            if let existing = map.annotations { map.removeAnnotations(existing) }
            map.addAnnotations(dots.map(LedgerAnnotation.init))
        }
        if coordinator.focus != focus {
            coordinator.focus = focus
            if let focus { map.setCenter(focus.coordinate, zoomLevel: 15, animated: !reduceMotion) }
        }
    }

    final class Coordinator: NSObject, MLNMapViewDelegate {
        var parent: NativeLedgerMap
        var focus: LedgerPoint?
        var dots: [LedgerMapDot] = []
        private var lastScale: MapScale?

        init(_ parent: NativeLedgerMap) { self.parent = parent }

        @objc func tap(_ recognizer: UITapGestureRecognizer) {
            guard let map = recognizer.view as? MLNMapView, recognizer.state == .ended else { return }
            let point = map.convert(recognizer.location(in: map), toCoordinateFrom: map)
            guard CLLocationCoordinate2DIsValid(point) else { return }
            parent.pick?(LedgerPoint(lat: point.latitude, lng: point.longitude))
        }

        func mapView(_ mapView: MLNMapView, viewFor annotation: MLNAnnotation) -> MLNAnnotationView? {
            guard let dot = (annotation as? LedgerAnnotation)?.marker else { return nil }
            let width: CGFloat = dot.current ? 15 : 24
            let view = MLNAnnotationView(reuseIdentifier: dot.current ? "current" : "record")
            view.frame = CGRect(x: 0, y: 0, width: width, height: width)
            view.backgroundColor = dot.current ? UIColor.systemBlue : UIColor(LedgerInk.accent)
            view.layer.cornerRadius = width / 2
            view.layer.borderWidth = 1.8
            view.layer.borderColor = UIColor(LedgerInk.paper).resolvedColor(with: mapView.traitCollection).cgColor
            let label = UILabel(frame: view.bounds)
            label.text = dot.label
            label.textColor = UIColor(LedgerInk.paper)
            label.textAlignment = .center
            label.font = .monospacedDigitSystemFont(ofSize: 11, weight: .semibold)
            view.addSubview(label)
            view.accessibilityLabel = dot.current ? "当前位置" : "\(dot.label) 条记录"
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
