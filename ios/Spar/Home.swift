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

/// One day in the feed, computed once per render.
private struct DayGroup: Identifiable {
    let day: String
    let entries: [LedgerRecord]
    let startsMonth: Bool
    let startsYear: Bool
    let monthCount: Int
    var id: String { day }
}

private let ledgerMonthAbbr = ["JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"]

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

    /// `LedgerState.items` is recomputed on every access, so resolve categories once per render.
    private var categoryIndex: [String: LedgerCategory] {
        var index: [String: LedgerCategory] = [:]
        for version in store.state.items.values { if let category = version.item.category { index[category.id] = category } }
        return index
    }
    private func filtered(_ categories: [String: LedgerCategory]) -> [LedgerRecord] {
        store.state.records.compactMap { item -> LedgerRecord? in
            guard let record = item.item.record else { return nil }
            let key = record.categoryID.flatMap { categories[$0]?.key } ?? ""
            let matchesCategory = filter == nil || filter == key
            let matchesPlace = placeFilter == nil || placeFilter?.contains(record.id) == true
            return matchesCategory && matchesPlace ? record : nil
        }
    }
    private static func group(_ records: [LedgerRecord]) -> [DayGroup] {
        let all = Dictionary(grouping: records, by: \.day)
        var byMonth: [Substring: Int] = [:]
        for r in records { byMonth[r.day.prefix(7), default: 0] += 1 }
        var previous = ""
        return all.keys.sorted(by: >).map { day in
            defer { previous = day }
            let entries = all[day] ?? []
            return DayGroup(day: day, entries: entries, startsMonth: previous.prefix(7) != day.prefix(7),
                startsYear: previous.prefix(4) != day.prefix(4), monthCount: byMonth[day.prefix(7)] ?? entries.count)
        }
    }
    private var spring: Animation? { reduceMotion ? nil : .spring(response: 0.29, dampingFraction: 0.91) }
    private var activeFilterName: String? {
        placeFilter != nil ? "地点筛选" : store.state.categories.first(where: { $0.key == filter })?.name ?? (filter == "" ? "未分类" : nil)
    }

    var body: some View {
        let categories = categoryIndex
        let records = filtered(categories)
        let groups = Self.group(records)
        ZStack {
            LedgerInk.paper.ignoresSafeArea()
            if store.storageError {
                VStack(spacing: Space.m) {
                    Image(systemName: "lock.trianglebadge.exclamationmark").font(.system(size: 28)).foregroundStyle(LedgerInk.seal)
                    Text("无法打开加密账本").font(LedgerType.title)
                    LedgerPill(title: "重试", action: store.open)
                }
            } else {
                timeline(records: records, groups: groups, categories: categories)
                    .opacity(showMap ? 0 : 1)
                    .allowsHitTesting(!showMap)
                    .accessibilityHidden(showMap)
                if showMap {
                    LedgerMapScreen(records: records, focus: focus, savedCamera: $mapPosition,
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
            Group {
                switch item {
                case .filters:
                    FilterSheet(store: store, selected: filter, hasPlace: placeFilter != nil,
                        close: { sheet = nil }, select: { filter = $0; visibleDay = nil; sheet = nil },
                        clearPlace: { placeFilter = nil; sheet = nil })
                        .presentationDetents([.medium, .large])
                case .devices:
                    LedgerDeviceSheet(store: store) { sheet = nil }
                        .presentationDetents([.medium, .large])
                case .editor(let draft, let revision):
                    LedgerEditor(store: store, draft: draft, revision: revision, close: { sheet = nil }) { id in
                        sheet = .details(id)
                    }
                    .presentationDetents([.medium, .large])
                case .details(let id):
                    if let current = store.state.items[id], !current.item.deleted, let record = current.item.record {
                        LedgerDetails(record: record, category: store.state.category(record.categoryID)?.name,
                            close: { sheet = nil }, edit: { sheet = .editor(record, current.revision) },
                            locate: { sheet = nil; focus = record.point; map(true) },
                            delete: { sheet = nil; remove(id) })
                            .presentationDetents([.medium, .large])
                    } else {
                        LedgerSheetHeader(title: "记录已删除", close: { sheet = nil })
                            .presentationDetents([.height(120)])
                    }
                case .conflict(let id):
                    if let conflict = store.state.conflicts[id] {
                        LedgerConflictView(conflict: conflict, close: { sheet = nil }) { keepMine in
                            run { try store.resolve(conflict, keepMine: keepMine); sheet = nil }
                        }
                        .presentationDetents([.medium, .large])
                    }
                }
            }
            .presentationDragIndicator(.visible)
            .presentationCornerRadius(Radius.lg)
            .presentationBackground(LedgerInk.paper)
        }
        .alert("Spår", isPresented: Binding(get: { warning != nil }, set: { if !$0 { warning = nil } })) {
            Button("完成", role: .cancel) { warning = nil }
        } message: { Text(warning ?? "") }
    }

    // MARK: Timeline

    private func timeline(records: [LedgerRecord], groups: [DayGroup], categories: [String: LedgerCategory]) -> some View {
        VStack(spacing: 0) {
            header(count: records.count)
            if let id = store.state.conflicts.keys.sorted().first {
                Button { sheet = .conflict(id) } label: {
                    HStack(spacing: Space.s) {
                        Image(systemName: "exclamationmark.arrow.triangle.2.circlepath").font(.system(size: 14, weight: .semibold))
                        Text("\(store.state.conflicts.count) 条记录需要确认版本").font(LedgerType.callout.weight(.medium))
                        Spacer()
                        Image(systemName: "chevron.right").font(.system(size: 11, weight: .semibold))
                    }
                    .foregroundStyle(LedgerInk.seal).padding(.horizontal, Space.l).frame(minHeight: 44)
                    .background(LedgerInk.sealSoft, in: RoundedRectangle(cornerRadius: Radius.md, style: .continuous))
                }
                .buttonStyle(LedgerPress()).padding(.horizontal, Space.l).padding(.bottom, Space.s)
            }
            Hairline()
            ScrollViewReader { reader in
                ZStack(alignment: .topLeading) {
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 0) {
                            Color.clear.frame(height: 0).id("top")
                            if groups.isEmpty { emptyState }
                            ForEach(groups) { group in
                                if group.startsMonth { monthHeader(group) }
                                dayBlock(group, categories: categories)
                            }
                            Color.clear.frame(height: 120).accessibilityHidden(true)
                        }.padding(.horizontal, Space.l)
                    }
                    .scrollIndicators(.hidden)
                    .refreshable { await store.sync() }
                    .simultaneousGesture(pullGesture)
                    .onChange(of: scrollRequest) { _, _ in
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.27)) { reader.scrollTo(visibleDay ?? "top", anchor: .top) }
                    }
                    if railOpen || railPull > 0 {
                        let fraction = railOpen ? 1 : min(1, railPull / 149)
                        LedgerInk.paper.opacity(0.48 * fraction)
                            .contentShape(Rectangle())
                            .onTapGesture { toggleRail(false) }
                            .transition(.opacity)
                        TimeRail(day: day, marked: Set(groups.map(\.day)), select: { seek($0, in: groups) })
                            .padding(Space.m)
                            .frame(width: 156, alignment: .topLeading)
                            .ledgerCard(radius: Radius.plaque)
                            .ledgerFloat()
                            .padding(.leading, Space.m).padding(.top, Space.m)
                            .offset(x: (fraction - 1) * 172)
                            .transition(.move(edge: .leading))
                    }
                }.clipped()
            }
        }
        .overlay(alignment: .bottom) { floatingControls }
    }

    private func header(count: Int) -> some View {
        VStack(alignment: .leading, spacing: Space.xs) {
            HStack(spacing: 0) {
                Button { toggleRail(!railOpen) } label: {
                    HStack(alignment: .center, spacing: 8) {
                        SparWordmark(size: 23)
                        HStack(alignment: .firstTextBaseline, spacing: 3) {
                            Text("\(count)").font(.system(size: 16, weight: .medium, design: .serif)).foregroundStyle(LedgerInk.accent)
                                .contentTransition(.numericText())
                            Text("条").font(.system(size: 11)).foregroundStyle(LedgerInk.muted)
                            Image(systemName: "chevron.down").font(.system(size: 9, weight: .bold)).foregroundStyle(LedgerInk.faint)
                                .rotationEffect(.degrees(railOpen ? 180 : 0))
                        }
                        .padding(.top, 5)
                    }
                    .frame(minHeight: 44).contentShape(Rectangle())
                }
                .buttonStyle(.plain).accessibilityLabel("Spår，\(count) 条记录，时间定位")
                syncDot.padding(.leading, Space.s)
                Spacer(minLength: 0)
                LedgerIcon(symbol: "line.3.horizontal.decrease", label: "筛选", style: .plain) { toggleRail(false); sheet = .filters }
                LedgerIcon(symbol: "map", label: "打开地图", style: .plain) { focus = nil; map(true) }
                LedgerIcon(symbol: "gearshape", label: "设备与同步", style: .plain) { toggleRail(false); sheet = .devices }
            }.frame(height: 52)
            if let name = activeFilterName {
                Button {
                    withAnimation(spring) { filter = nil; placeFilter = nil }
                } label: {
                    HStack(spacing: 5) {
                        Text(name).font(.system(size: 10, weight: .semibold)).tracking(0.5)
                        Image(systemName: "xmark").font(.system(size: 8, weight: .bold))
                    }
                    .foregroundStyle(LedgerInk.seal).padding(.horizontal, 8).frame(height: 24)
                    .background(LedgerInk.sealSoft, in: RoundedRectangle(cornerRadius: Radius.chop, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: Radius.chop, style: .continuous)
                        .strokeBorder(LedgerInk.seal.opacity(0.35), lineWidth: 0.5))
                    .frame(minHeight: 32).contentShape(Rectangle())
                }
                .buttonStyle(LedgerPress()).accessibilityLabel("清除筛选 \(name)")
            }
        }
        .padding(.leading, Space.l).padding(.trailing, Space.xs)
    }

    private var syncDot: some View {
        let color: Color = store.syncError != nil ? LedgerInk.seal
            : store.status == "两端已同步" ? LedgerInk.accent : LedgerInk.faint
        return Circle().fill(color).frame(width: 6, height: 6)
            .accessibilityLabel(store.syncError ?? store.status)
    }

    private var emptyState: some View {
        VStack(spacing: Space.m) {
            Image(systemName: "book.closed").font(.system(size: 30, weight: .light)).foregroundStyle(LedgerInk.faint)
            Text(store.state.records.isEmpty ? "从今天开始记一笔" : "没有符合条件的记录").font(LedgerType.title)
            Text(store.state.records.isEmpty ? "吃过的、用过的、去过的，都值得留下一行" : "换个品类，或清除地点筛选")
                .font(LedgerType.caption).foregroundStyle(LedgerInk.muted)
            if store.state.records.isEmpty {
                LedgerPill(title: "写第一条", symbol: "plus", action: newEntry).padding(.top, Space.s)
            }
        }
        .multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.top, 88)
    }

    private func monthHeader(_ group: DayGroup) -> some View {
        let monthIndex = max(1, min(12, Int(group.day.dropFirst(5).prefix(2)) ?? 1))
        let abbr = ledgerMonthAbbr[monthIndex - 1]
        return VStack(spacing: 0) {
            Rectangle().fill(LedgerInk.ink.opacity(0.8)).frame(height: 1)
            HStack(alignment: .firstTextBaseline, spacing: 0) {
                Text("\(monthIndex)").font(.system(size: 28, weight: .semibold, design: .serif))
                Text("月").font(.system(size: 13, design: .serif)).foregroundStyle(LedgerInk.muted)
                    .padding(.leading, 1)
                Text(" · \(abbr)\(group.startsYear ? " \(group.day.prefix(4))" : "")")
                    .font(.system(size: 10, weight: .medium)).monospacedDigit().tracking(1)
                    .foregroundStyle(LedgerInk.faint).padding(.leading, Space.xs)
                Spacer()
                Text("\(group.monthCount) 条").font(.system(size: 11, weight: .medium)).monospacedDigit()
                    .foregroundStyle(LedgerInk.faint)
            }
            .padding(.vertical, Space.s)
            Hairline()
        }
        .padding(.top, Space.l)
        .accessibilityAddTraits(.isHeader)
        .id("month-\(group.day)")
    }

    private func dayBlock(_ group: DayGroup, categories: [String: LedgerCategory]) -> some View {
        let isToday = group.day == LedgerDay.today
        return VStack(spacing: 0) {
            HStack(alignment: .top, spacing: 0) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(group.day.suffix(2)).font(.system(size: 22, design: .serif))
                        .foregroundStyle(isToday ? LedgerInk.accent : LedgerInk.ink)
                    Text(isToday ? "今天" : "周\(LedgerDay.weekday(group.day))")
                        .font(.system(size: 10, weight: isToday ? .semibold : .regular))
                        .foregroundStyle(isToday ? LedgerInk.seal : LedgerInk.faint)
                }
                .frame(width: 46, alignment: .leading).padding(.top, 9).padding(.bottom, 9)
                .accessibilityElement(children: .combine)
                VStack(spacing: 0) {
                    ForEach(Array(group.entries.enumerated()), id: \.element.id) { index, value in
                        if index > 0 { Hairline().padding(.leading, Space.m) }
                        LedgerRow(record: value, category: value.categoryID.flatMap { categories[$0]?.name },
                            revealed: revealed == value.id, disabled: railOpen,
                            open: {
                                if revealed != nil { revealed = nil }
                                else { sheet = .details(value.id) }
                            }, locate: { focus = value.point; map(true) }, reveal: { revealed = $0 ? value.id : nil },
                            delete: { remove(value.id) })
                    }
                }
            }
            .overlay(alignment: .topLeading) {
                Rectangle().fill(LedgerInk.rule).frame(width: 0.5).offset(x: 46)
            }
            Hairline()
        }
        .id(group.day)
    }

    @ViewBuilder private var floatingControls: some View {
        HStack(alignment: .bottom, spacing: Space.m) {
            if let undo = store.undoVersion {
                LedgerToast(text: "已删除记录", actionLabel: "撤销") { run { try store.undoDelete() } }
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .task(id: undo.item.id) {
                        try? await Task.sleep(for: .seconds(5))
                        if !Task.isCancelled { withAnimation(spring) { store.clearUndo() } }
                    }
            }
            Spacer(minLength: 0)
            if !showMap {
                Button(action: newEntry) {
                    Image(systemName: "plus").font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(LedgerInk.onInk).frame(width: 50, height: 50)
                        .background(Circle().fill(LedgerInk.ink)).ledgerFloat()
                }
                .buttonStyle(LedgerPress()).accessibilityLabel("新记录")
            }
        }
        .padding(.horizontal, Space.l).padding(.bottom, Space.s)
        .animation(spring, value: store.undoVersion?.item.id)
    }

    // MARK: Actions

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

    private func newEntry() {
        toggleRail(false)
        var entry = LedgerRecord()
        entry.categoryID = store.state.categories.first(where: { $0.key == filter })?.id
        sheet = .editor(entry, nil)
    }
    private func toggleRail(_ open: Bool) {
        withAnimation(spring) { railOpen = open; revealed = nil }
    }
    private func seek(_ target: String, in groups: [DayGroup]) {
        day = target
        let dates = groups.map(\.day)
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

// MARK: - Record card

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
    private let revealWidth: CGFloat = 80

    private var snippet: String? {
        guard !record.review.isEmpty, record.title != String(record.review.prefix(28)), record.title != record.review else { return nil }
        return record.review
    }
    private var offset: CGFloat { min(0, max(-170, (revealed ? -revealWidth : 0) + travel)) }

    var body: some View {
        card
            .offset(x: offset)
            .animation(reduceMotion ? nil : .spring(response: 0.25, dampingFraction: 0.89), value: revealed)
            .background(alignment: .trailing) {
                if revealed || travel < 0 {
                    Button(role: .destructive, action: delete) {
                        VStack(spacing: 3) {
                            Image(systemName: "trash").font(.system(size: 14, weight: .semibold))
                            Text("删除").font(LedgerType.label)
                        }
                        .foregroundStyle(LedgerInk.onInk)
                        .frame(width: max(revealWidth - Space.xs, -offset)).frame(maxHeight: .infinity)
                        .background(LedgerInk.seal, in: RoundedRectangle(cornerRadius: Radius.chop, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
            .clipped()
            .simultaneousGesture(
                DragGesture(minimumDistance: 12).updating($travel) { value, distance, _ in
                    let x = value.translation.width
                    guard !disabled, abs(x) > abs(value.translation.height) * 1.25, revealed || x < 0 else { return }
                    distance = x
                }.onEnded { value in
                    let x = value.translation.width
                    guard !disabled, abs(x) > abs(value.translation.height) * 1.25 else { return }
                    if x < -150 { delete() }
                    else if x < -32 { reveal(true) }
                    else if x > 30, revealed { reveal(false) }
                }
            )
            .sensoryFeedback(.impact(weight: .light), trigger: revealed)
            .accessibilityAction(named: "删除", delete)
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(alignment: .center, spacing: Space.s) {
                Text(record.title).font(LedgerType.catalogueTitle).lineLimit(1)
                Spacer(minLength: Space.s)
                if !record.time.isEmpty {
                    Text(record.time).font(.system(size: 11, weight: .medium)).monospacedDigit().foregroundStyle(LedgerInk.faint)
                }
                if record.point != nil {
                    Button(action: locate) {
                        CatPawView(size: 13).frame(width: 24, height: 22).contentShape(Rectangle())
                    }
                    .buttonStyle(LedgerPress()).accessibilityLabel("在地图定位 \(record.title)")
                }
            }
            if !record.detail.isEmpty || category != nil || record.score != nil {
                HStack(alignment: .center, spacing: 6) {
                    Text(record.detail).font(LedgerType.caption).foregroundStyle(LedgerInk.muted).lineLimit(1)
                    Spacer(minLength: Space.s)
                    if let category { SealTag(text: category) }
                    if let score = record.score { ScoreStars(score: score, size: 10) }
                }
            }
            if let snippet {
                Text(snippet).font(.system(size: 12.5)).foregroundStyle(LedgerInk.muted).lineLimit(1)
            }
        }
        .padding(.leading, Space.m).padding(.trailing, Space.xs).padding(.vertical, 9)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(LedgerInk.paper)
        .contentShape(Rectangle())
        .onTapGesture(perform: open)
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isButton)
        .accessibilityAction(.default, open)
    }
}
