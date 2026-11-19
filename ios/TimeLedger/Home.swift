import SwiftUI

private enum LedgerSheet: Identifiable {
    case filters, devices, details(String), editor(LedgerRecord, Int?), conflict(String)
    var id: String {
        switch self {
        case .filters: "filters"
        case .devices: "devices"
        case .details(let id): "details/\(id)"
        case .editor(let draft, _): "editor/\(draft.id)"
        case .conflict(let id): "conflict/\(id)"
        }
    }
}

@MainActor
struct LedgerHome: View {
    @ObservedObject var store: LedgerStore
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var showMap = false
    @State private var sheet: LedgerSheet?
    @State private var railOpen = false
    @GestureState private var railPull: CGFloat = 0
    @State private var day = LedgerDay.today
    @State private var filter: String?
    @State private var placeFilter: Set<String>?
    @State private var focus: LedgerPoint?
    @State private var mapPosition: LedgerMapCamera?
    @State private var visibleDay: String?
    @State private var scrollRequest = UUID()
    @State private var revealed: String?
    @State private var warning: String?

    private var filtered: [LedgerVersion] {
        store.state.records.filter { item in
            guard let record = item.item.record else { return false }
            return (filter == nil || filter == (store.state.category(record.categoryID)?.key ?? ""))
                && (placeFilter == nil || placeFilter?.contains(record.id) == true)
        }
    }
    private var groups: [(String, [LedgerVersion])] {
        let all = Dictionary(grouping: filtered) { $0.item.record?.day ?? "" }
        return all.keys.sorted(by: >).map { ($0, all[$0] ?? []) }
    }
    private var spring: Animation? { reduceMotion ? nil : .spring(response: 0.29, dampingFraction: 0.91) }

    var body: some View {
        ZStack {
            LedgerInk.paper.ignoresSafeArea()
            if store.storageError {
                VStack(spacing: 8) {
                    Text("无法打开加密账本")
                    Button("重试", action: store.open)
                }
            } else {
                timeline
                    .opacity(showMap ? 0 : 1)
                    .allowsHitTesting(!showMap)
                    .accessibilityHidden(showMap)
                if showMap {
                    LedgerMapScreen(records: filtered.compactMap(\.item.record), focus: focus, savedCamera: $mapPosition,
                        back: { map(false) }, filters: { sheet = .filters }) { ids in
                            if ids.count == 1, let id = ids.first { sheet = .details(id) }
                            else { placeFilter = Set(ids); map(false) }
                        }
                        .transition(.opacity)
                }
            }
        }
        .foregroundStyle(LedgerInk.ink)
        .sheet(item: $sheet) { item in
            switch item {
            case .filters:
                FilterSheet(store: store, selected: filter, hasPlace: placeFilter != nil,
                    close: { sheet = nil }, select: { filter = $0; visibleDay = nil; sheet = nil },
                    clearPlace: { placeFilter = nil; sheet = nil }, devices: { sheet = .devices })
                    .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
            case .devices:
                LedgerDeviceSheet(store: store) { sheet = nil }
                    .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
            case .editor(let draft, let revision):
                LedgerEditor(store: store, draft: draft, revision: revision, close: { sheet = nil }) { id in
                    sheet = .details(id)
                }
                .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
            case .details(let id):
                if let current = store.state.items[id], !current.item.deleted, let record = current.item.record {
                    LedgerDetails(record: record, category: store.state.category(record.categoryID)?.name,
                        close: { sheet = nil }, edit: { sheet = .editor(record, current.revision) },
                        locate: { sheet = nil; focus = record.point; map(true) },
                        delete: { sheet = nil; remove(id) })
                        .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
                } else {
                    LedgerSheetHeader(title: "记录已删除", close: { sheet = nil })
                }
            case .conflict(let id):
                if let conflict = store.state.conflicts[id] {
                    LedgerConflictView(conflict: conflict, close: { sheet = nil }) { keepMine in
                        run { try store.resolve(conflict, keepMine: keepMine); sheet = nil }
                    }
                    .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
                }
            }
        }
        .alert("时间账本", isPresented: Binding(get: { warning != nil }, set: { if !$0 { warning = nil } })) {
            Button("完成", role: .cancel) { warning = nil }
        } message: { Text(warning ?? "") }
    }

    private var timeline: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                Button { toggleRail(!railOpen) } label: {
                    HStack(spacing: 4) {
                        Text("\(filtered.count)").font(.system(size: 28, design: .serif)).foregroundStyle(LedgerInk.accent)
                        Text("条记录").font(.system(size: 13))
                        Image(systemName: "chevron.right").rotationEffect(.degrees(railOpen ? 90 : 0))
                            .font(.system(size: 9, weight: .medium)).foregroundStyle(LedgerInk.muted)
                    }.frame(height: 46).contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityLabel("时间定位")
                if let text = placeFilter != nil ? "地点筛选" : store.state.categories.first(where: { $0.key == filter })?.name {
                    Text(text).font(.caption2).foregroundStyle(LedgerInk.accent).lineLimit(1).padding(.leading, 7)
                }
                Spacer(minLength: 0)
                LedgerIcon(symbol: "ellipsis", label: "更多") { toggleRail(false); sheet = .filters }
                LedgerIcon(symbol: "map", label: "打开地图") { focus = nil; map(true) }
                LedgerIcon(symbol: "plus", label: "新记录", size: 20, tint: LedgerInk.accent) {
                    toggleRail(false)
                    var entry = LedgerRecord()
                    entry.categoryID = store.state.categories.first(where: { $0.key == filter })?.id
                    sheet = .editor(entry, nil)
                }
            }.padding(.leading, 17).padding(.trailing, 8)
            Rectangle().fill(LedgerInk.rule).frame(height: 1 / 3)
            if let id = store.state.conflicts.keys.sorted().first {
                Button("\(store.state.conflicts.count) 条记录需要确认版本") { sheet = .conflict(id) }
                    .font(.footnote).frame(maxWidth: .infinity, alignment: .leading).padding(12)
            }
            ScrollViewReader { reader in
                ZStack(alignment: .topLeading) {
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            Color.clear.frame(height: 0).id("top")
                            if groups.isEmpty {
                                Text(store.state.records.isEmpty ? "点 ＋ 写下第一条记录" : "暂无符合条件的记录")
                                    .font(.footnote).foregroundStyle(LedgerInk.muted)
                                    .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 24)
                            }
                            ForEach(Array(groups.enumerated()), id: \.element.0) { index, group in
                                let previous = index == 0 ? "" : groups[index - 1].0
                                if previous.prefix(7) != group.0.prefix(7) {
                                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                                        Text("\(Int(group.0.dropFirst(5).prefix(2)) ?? 0)月").font(.system(size: 22, weight: .semibold))
                                        if previous.prefix(4) != group.0.prefix(4) {
                                            Text(group.0.prefix(4)).font(.caption2).foregroundStyle(LedgerInk.muted)
                                        }
                                        Spacer()
                                    }.padding(.top, 12).padding(.bottom, 5).id("month-\(group.0)")
                                }
                                Rectangle().fill(LedgerInk.rule).frame(height: 1 / 3)
                                HStack(alignment: .top, spacing: 0) {
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text(group.0.suffix(2)).font(.system(size: 28, design: .serif)).foregroundStyle(LedgerInk.accent)
                                        Text("周\(LedgerDay.weekday(group.0))").font(.caption2).foregroundStyle(LedgerInk.muted)
                                    }.padding(.top, 8).frame(width: 55, alignment: .leading)
                                    VStack(spacing: 0) {
                                        ForEach(group.1, id: \.item.id) { entry in
                                            if let value = entry.item.record {
                                                if entry.item.id != group.1.first?.item.id {
                                                    Rectangle().fill(LedgerInk.rule).frame(height: 1 / 3)
                                                }
                                                LedgerRow(record: value, category: store.state.category(value.categoryID)?.name,
                                                    revealed: revealed == value.id, disabled: railOpen,
                                                    open: {
                                                        if revealed != nil { revealed = nil }
                                                        else { sheet = .details(value.id) }
                                                    }, locate: { focus = value.point; map(true) }, reveal: { revealed = $0 ? value.id : nil },
                                                    delete: { remove(value.id) })
                                            }
                                        }
                                    }
                                }.id(group.0)
                            }
                            Color.clear.frame(height: 235).accessibilityHidden(true)
                        }.padding(.horizontal, 16)
                    }
                    .scrollIndicators(.hidden)
                    .refreshable { await store.sync() }
                    .simultaneousGesture(pullGesture)
                    .onChange(of: scrollRequest) { _, _ in
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.27)) { reader.scrollTo(visibleDay ?? "top", anchor: .top) }
                    }
                    if railOpen {
                        Rectangle().fill(.clear).contentShape(Rectangle()).onTapGesture { toggleRail(false) }
                    }
                    if railOpen || railPull > 0 {
                        let fraction = railOpen ? 1 : min(1, railPull / 149)
                        TimeRail(day: day, marked: Set(groups.map(\.0)), select: seek)
                            .padding(.leading, 15).padding(.top, 14)
                            .frame(width: 174, alignment: .topLeading)
                            .frame(maxHeight: .infinity, alignment: .topLeading)
                            .background {
                                Rectangle().fill(.ultraThinMaterial).mask {
                                    LinearGradient(colors: [.black, .black, .black.opacity(0.72), .clear],
                                        startPoint: .leading, endPoint: .trailing)
                                }.overlay {
                                    LinearGradient(colors: [LedgerInk.paper, LedgerInk.paper.opacity(0.92),
                                        LedgerInk.paper.opacity(0.37), .clear], startPoint: .leading, endPoint: .trailing)
                                }
                            }
                            .offset(x: (fraction - 1) * 174).opacity(fraction)
                            .transition(.offset(x: -150).combined(with: .opacity))
                    }
                }.clipped()
            }
            if let undo = store.undoVersion {
                HStack {
                    Text("已删除记录").font(.footnote)
                    Spacer()
                    Button("撤销") { run { try store.undoDelete() } }.frame(minHeight: 44)
                }
                .padding(.horizontal, 15)
                .background(LedgerInk.field, in: RoundedRectangle(cornerRadius: 13))
                .padding(.horizontal, 13)
                .task(id: undo.item.id) {
                    try? await Task.sleep(for: .seconds(5))
                    if !Task.isCancelled { store.clearUndo() }
                }
            }
        }
    }

    private var pullGesture: some Gesture {
        DragGesture(minimumDistance: 12).updating($railPull) { drag, value, _ in
            if !railOpen, drag.translation.width > abs(drag.translation.height) * 1.25 {
                value = drag.translation.width
            }
        }.onEnded { drag in
            if !railOpen, drag.translation.width > 38, drag.translation.width > abs(drag.translation.height) * 1.25 {
                toggleRail(true)
            }
        }
    }

    private func toggleRail(_ open: Bool) {
        withAnimation(spring) { railOpen = open; revealed = nil }
    }
    private func seek(_ target: String) {
        day = target
        let dates = groups.map(\.0)
        visibleDay = target == LedgerDay.today ? "top" : dates.first(where: { $0 <= target }) ?? dates.last
        scrollRequest = UUID()
    }
    private func map(_ open: Bool) {
        toggleRail(false)
        if open { placeFilter = nil }
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.22)) { showMap = open }
    }
    private func run(_ action: () throws -> Void) {
        do { try action() } catch { warning = error.localizedDescription }
    }
    private func remove(_ id: String) {
        run { try store.delete(id); revealed = nil }
    }
}

private struct LedgerRow: View {
    let record: LedgerRecord
    let category: String?
    let revealed: Bool
    let disabled: Bool
    let open: () -> Void
    let locate: () -> Void
    let reveal: (Bool) -> Void
    let delete: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @GestureState private var travel: CGFloat = 0

    var body: some View {
        ZStack(alignment: .trailing) {
            if revealed || travel < 0 {
                Button("删除", role: .destructive, action: delete).font(.footnote)
                    .foregroundStyle(.white).frame(width: 72, height: 66).background(Color.red)
                    .buttonStyle(.plain)
            }
            HStack(alignment: .top, spacing: 8) {
                Button(action: open) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(record.title).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                        if !record.detail.isEmpty { Text(record.detail).font(.system(size: 12)).foregroundStyle(LedgerInk.muted).lineLimit(1) }
                    }.padding(.top, 6).frame(maxWidth: .infinity, minHeight: 66, alignment: .topLeading).contentShape(Rectangle())
                }.buttonStyle(.plain)
                VStack(alignment: .trailing, spacing: 0) {
                    Text([record.time, category ?? ""].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(.system(size: 11)).monospacedDigit().foregroundStyle(LedgerInk.muted).lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .trailing).frame(height: 22)
                    if record.point != nil {
                        LedgerIcon(symbol: "mappin", label: "在地图定位 \(record.title)", size: 15, tint: LedgerInk.accent, action: locate)
                    } else { Color.clear.frame(height: 44).accessibilityHidden(true) }
                }.frame(width: 88)
            }.background(LedgerInk.paper)
                .offset(x: min(0, max(-156, (revealed ? -72 : 0) + travel)))
                .animation(reduceMotion ? nil : .spring(response: 0.25, dampingFraction: 0.89), value: revealed)
                .contentShape(Rectangle())
                .simultaneousGesture(
                    DragGesture(minimumDistance: 12).updating($travel) { value, distance, _ in
                        let x = value.translation.width
                        guard !disabled, abs(x) > abs(value.translation.height) * 1.25, revealed || x < 0 else { return }
                        distance = x
                    }.onEnded { value in
                        let x = value.translation.width
                        guard !disabled, abs(x) > abs(value.translation.height) * 1.25 else { return }
                        if x < -132 { delete() }
                        else if x < -32 { reveal(true) }
                        else if x > 30, revealed { reveal(false) }
                    }
                )
        }.clipped()
    }
}
