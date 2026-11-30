import SwiftUI

@MainActor
struct LedgerEditor: View {
    @ObservedObject var store: LedgerStore
    @State var draft: LedgerRecord
    let revision: Int?
    let close: () -> Void
    let saved: (String) -> Void
    @State private var brandTouched = false
    @State private var brandsVisible = false
    @State private var allBrands = false
    @State private var picker: FieldPicker?
    @State private var warning: String?

    private enum FieldPicker: String, Identifiable { case date, time, place, category; var id: Self { self } }

    var body: some View {
        VStack(spacing: 0) {
            LedgerSheetHeader(title: revision == nil ? "新记录" : "编辑记录", cancel: "取消",
                actionLabel: "保存", close: close, action: save)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    HStack {
                        LedgerChip(title: "\(LedgerDay.title(draft.day)) · 周\(LedgerDay.weekday(draft.day))",
                            symbol: "calendar", filled: true) { brandsVisible = false; picker = .date }
                        Spacer()
                    }
                    TextField("写下产品…", text: Binding(get: { draft.product }, set: {
                        draft.product = String($0.prefix(160))
                        if !brandTouched && revision == nil { draft.brand = store.state.brand(for: draft.product) ?? "" }
                        brandsVisible = false
                    }), axis: .vertical)
                    .font(LedgerType.title).lineLimit(1...3).accessibilityLabel("产品")
                    .padding(.top, Space.s)
                    brandRow.zIndex(3)
                    Hairline().padding(.vertical, Space.m)
                    Text("感受").ledgerLabel()
                    TextField("写下感受…", text: Binding(get: { draft.review }, set: {
                        draft.review = String($0.prefix(8000)); brandsVisible = false
                    }), axis: .vertical)
                    .font(LedgerType.body).lineSpacing(4).lineLimit(3...8).accessibilityLabel("评价")
                    .padding(.top, Space.s)
                    Hairline().padding(.vertical, Space.m)
                    HStack(spacing: 0) {
                        Text("评分").ledgerLabel()
                        Spacer()
                        ForEach(1...5, id: \.self) { value in
                            let on = value <= (draft.score ?? 0)
                            LedgerIcon(symbol: on ? "star.fill" : "star", label: "\(value) 分", size: 18,
                                tint: on ? LedgerInk.seal : LedgerInk.faint, style: .plain) {
                                brandsVisible = false
                                draft.score = draft.score == value ? nil : value
                            }
                            .padding(.horizontal, -3)
                        }
                    }
                    .sensoryFeedback(.selection, trigger: draft.score)
                    Hairline().padding(.vertical, Space.s)
                    HStack(spacing: Space.s) {
                        LedgerChip(title: draft.place.isEmpty ? (draft.point == nil ? "地点" : "已落点") : draft.place,
                            symbol: "mappin", filled: !draft.place.isEmpty || draft.point != nil) { open(.place) }
                        LedgerChip(title: store.state.category(draft.categoryID)?.name ?? "品类", symbol: "tag",
                            filled: draft.categoryID != nil) { open(.category) }
                        LedgerChip(title: draft.time.isEmpty ? "时间" : draft.time, symbol: "clock",
                            filled: !draft.time.isEmpty) { open(.time) }
                            .layoutPriority(1)
                    }
                    if let warning { ErrorText(warning).padding(.top, Space.m) }
                }
                .padding(.horizontal, Space.l + Space.xs).padding(.top, Space.s).padding(.bottom, Space.xl)
            }
            .scrollDismissesKeyboard(.interactively).scrollIndicators(.hidden)
        }
        .background(LedgerInk.paper.ignoresSafeArea())
        .sheet(item: $picker) { field in
            Group {
                switch field {
                case .date:
                    LedgerDatePicker(day: draft.day, close: { picker = nil }) { draft.day = $0; picker = nil }
                        .presentationDetents([.height(480)])
                case .time:
                    LedgerTimePicker(time: draft.time, close: { picker = nil }) { draft.time = $0; picker = nil }
                        .presentationDetents([.height(360)])
                case .category:
                    CategorySheet(store: store, title: "品类", selected: store.state.category(draft.categoryID)?.key,
                        close: { picker = nil }, selectedCategory: { draft.categoryID = $0?.id; picker = nil })
                        .presentationDetents([.medium, .large])
                case .place:
                    LedgerPlacePicker(record: draft, close: { picker = nil }) { name, point in
                        draft.place = name; draft.point = point; picker = nil
                    }.presentationDetents([.large])
                }
            }
            .presentationCornerRadius(Radius.lg)
            .presentationBackground(LedgerInk.paper)
        }
    }

    private var brandRow: some View {
        HStack(spacing: Space.s) {
            Text("品牌").ledgerLabel()
            TextField("可选", text: Binding(get: { draft.brand }, set: {
                draft.brand = String($0.prefix(160)); brandTouched = true; allBrands = false; brandsVisible = true
            }))
            .font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
            LedgerIcon(symbol: "chevron.down", label: "历史品牌", size: 11, tint: LedgerInk.muted, style: .plain) {
                allBrands = true; brandsVisible.toggle()
            }
        }
        .overlay(alignment: .topLeading) {
            let choices = Array(store.state.brands(matching: allBrands ? "" : draft.brand).prefix(7))
            if brandsVisible && !choices.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(choices, id: \.self) { brand in
                        if brand != choices.first { Hairline().padding(.leading, Space.m) }
                        Button {
                            brandTouched = true; draft.brand = brand; brandsVisible = false
                        } label: {
                            Text(brand).font(LedgerType.callout).lineLimit(1)
                                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                .padding(.horizontal, Space.m).contentShape(Rectangle())
                        }.buttonStyle(.plain)
                    }
                }
                .frame(width: 220)
                .ledgerCard().ledgerFloat()
                .offset(x: 36, y: 44)
                .transition(.opacity.combined(with: .scale(scale: 0.97, anchor: .top)))
            }
        }
    }

    private func open(_ field: FieldPicker) { brandsVisible = false; picker = field }

    private func save() {
        do {
            if try store.save(draft, revision: revision) { saved(draft.id) }
            else { warning = "至少写下一项再保存" }
        } catch { warning = error.localizedDescription }
    }
}

private struct LedgerDatePicker: View {
    @State private var selected: Date
    let close: () -> Void
    let save: (String) -> Void
    /// Day keys are calendar dates without zone; edit them in a UTC calendar so the key round-trips exactly.
    private static let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        calendar.locale = Locale(identifier: "zh_CN")
        calendar.firstWeekday = 2
        return calendar
    }()

    init(day: String, close: @escaping () -> Void, save: @escaping (String) -> Void) {
        _selected = State(initialValue: LedgerDay.date(day))
        self.close = close; self.save = save
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            LedgerSheetHeader(title: "日期", cancel: "取消", actionLabel: "完成", close: close,
                action: { save(LedgerDay.key(selected)) })
            HStack(alignment: .firstTextBaseline, spacing: Space.s) {
                Text(LedgerDay.title(LedgerDay.key(selected))).font(LedgerType.title)
                Text("周\(LedgerDay.weekday(LedgerDay.key(selected)))").font(LedgerType.caption).foregroundStyle(LedgerInk.muted)
                Spacer()
                Button("今天") { selected = LedgerDay.date(LedgerDay.today) }
                    .font(LedgerType.callout.weight(.medium)).frame(minHeight: 44)
            }
            .padding(.horizontal, Space.l + Space.xs)
            DatePicker("日期", selection: $selected, displayedComponents: .date)
                .datePickerStyle(.graphical).labelsHidden()
                .environment(\.calendar, Self.calendar).environment(\.timeZone, Self.calendar.timeZone)
                .environment(\.locale, Locale(identifier: "zh_CN"))
                .padding(.horizontal, Space.m)
            Spacer(minLength: 0)
        }
        .background(LedgerInk.paper.ignoresSafeArea())
    }
}

private struct LedgerTimePicker: View {
    @State private var hour: Int
    @State private var minute: Int
    let close: () -> Void
    let save: (String) -> Void
    init(time: String, close: @escaping () -> Void, save: @escaping (String) -> Void) {
        let pieces = time.split(separator: ":").compactMap { Int($0) }
        let now = Calendar.current.dateComponents([.hour, .minute], from: Date())
        _hour = State(initialValue: pieces.first ?? now.hour ?? 12)
        _minute = State(initialValue: pieces.count > 1 ? pieces[1] : (now.minute ?? 0))
        self.close = close; self.save = save
    }
    private var label: String { String(format: "%02d:%02d", hour, minute) }
    var body: some View {
        VStack(alignment: .leading, spacing: Space.xs) {
            LedgerSheetHeader(title: "时间", cancel: "取消", actionLabel: "完成", close: close, action: { save(label) })
            Text(label).font(.system(size: 40, weight: .semibold, design: .serif)).monospacedDigit()
                .contentTransition(.numericText()).padding(.horizontal, Space.l + Space.xs)
            Text("小时").ledgerLabel().padding(.horizontal, Space.l + Space.xs).padding(.top, Space.s)
            LedgerWheel(values: 0..<24, selected: $hour) { "\($0)" }
            Text("分钟").ledgerLabel().padding(.horizontal, Space.l + Space.xs)
            LedgerWheel(values: 0..<60, selected: $minute) { String(format: "%02d", $0) }
            Button("清除时间") { save("") }.font(LedgerType.callout).foregroundStyle(LedgerInk.seal)
                .padding(.horizontal, Space.l + Space.xs).frame(minHeight: 44)
            Spacer(minLength: 0)
        }
        .background(LedgerInk.paper.ignoresSafeArea())
    }
}

private struct LedgerPlacePicker: View {
    @State private var name: String
    @State private var point: LedgerPoint?
    @State private var focus: LedgerPoint?
    @State private var lookup: LedgerPoint?
    @State private var editCount = 0
    @StateObject private var locator = LedgerLocator()
    let close: () -> Void
    let save: (String, LedgerPoint?) -> Void

    init(record: LedgerRecord, close: @escaping () -> Void, save: @escaping (String, LedgerPoint?) -> Void) {
        _name = State(initialValue: record.place)
        _point = State(initialValue: record.point)
        _focus = State(initialValue: record.point)
        self.close = close; self.save = save
    }
    var body: some View {
        VStack(alignment: .leading, spacing: Space.m) {
            LedgerSheetHeader(title: "地点", cancel: "取消", actionLabel: "完成", close: close,
                action: { save(name.trimmingCharacters(in: .whitespacesAndNewlines), point) })
            HStack(spacing: Space.s) {
                Image(systemName: "mappin").font(.system(size: 13, weight: .semibold)).foregroundStyle(LedgerInk.muted)
                TextField("地点名称", text: Binding(get: { name }, set: { name = String($0.prefix(200)); editCount += 1 }))
                    .font(LedgerType.body)
                if !name.isEmpty || point != nil {
                    Button { name = ""; point = nil; lookup = nil } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(LedgerInk.faint)
                    }.accessibilityLabel("清除地点").frame(minWidth: 32, minHeight: 44)
                }
            }
            .padding(.horizontal, Space.m)
            .background(LedgerInk.field, in: RoundedRectangle(cornerRadius: Radius.md, style: .continuous))
            .padding(.horizontal, Space.l)
            ZStack(alignment: .bottomTrailing) {
                LedgerMapSurface(dots: point.map { [LedgerMapDot(id: "chosen", point: $0, label: "·", selected: true)] } ?? [],
                    focus: focus, pick: mark)
                LedgerIcon(symbol: "location", label: "获取当前位置", size: 16, style: .floating, action: locator.locate)
                    .padding(.trailing, Space.s).padding(.bottom, Space.l)
            }
            .clipShape(RoundedRectangle(cornerRadius: Radius.lg, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: Radius.lg, style: .continuous).strokeBorder(LedgerInk.rule))
            .padding(.horizontal, Space.l)
            Text(locator.warning ?? (point == nil ? "轻点地图落点，或直接输入名称" : "已落点，地点名称可修改"))
                .font(LedgerType.caption).foregroundStyle(locator.warning == nil ? LedgerInk.muted : LedgerInk.seal)
                .padding(.horizontal, Space.l).padding(.bottom, Space.m)
        }
        .background(LedgerInk.paper.ignoresSafeArea())
        .onChange(of: locator.point) { _, value in
            if let value { focus = value; mark(value) }
        }
        .task(id: lookup) {
            guard let chosen = lookup else { return }
            let edit = editCount
            let suggested = await ledgerPlaceName(chosen)
            if !Task.isCancelled && point == chosen && edit == editCount && !suggested.isEmpty { name = suggested }
        }
    }
    private func mark(_ point: LedgerPoint) { self.point = point; lookup = point }
}

@MainActor
struct CategorySheet: View {
    @ObservedObject var store: LedgerStore
    let title: String
    let selected: String?
    let close: () -> Void
    let selectedCategory: (LedgerCategory?) -> Void
    @State private var adding = false
    @State private var label = ""
    @State private var warning: String?

    var body: some View {
        VStack(spacing: 0) {
            LedgerSheetHeader(title: title, close: close)
            ScrollView {
                VStack(alignment: .leading, spacing: Space.m) {
                    ChoiceGroup {
                        ChoiceRow(label: "未分类", active: selected == nil, divided: false) { selectedCategory(nil) }
                        ForEach(store.state.categories) { category in
                            ChoiceRow(label: category.name, active: category.key == selected) { selectedCategory(category) }
                        }
                    }
                    ChoiceGroup {
                        ChoiceRow(label: "新增品类", symbol: "plus", tint: LedgerInk.accent, divided: false) { label = ""; adding = true }
                    }
                    if let warning { ErrorText(warning) }
                }
                .padding(.horizontal, Space.l).padding(.bottom, Space.xl)
            }
        }
        .background(LedgerInk.paper.ignoresSafeArea())
        .alert("新增品类", isPresented: $adding) {
            TextField("品类名称", text: $label)
            Button("取消", role: .cancel) {}
            Button("保存") {
                do { if let item = try store.addCategory(label) { selectedCategory(item) } }
                catch { warning = error.localizedDescription }
            }.disabled(label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }
}

@MainActor
struct FilterSheet: View {
    @ObservedObject var store: LedgerStore
    let selected: String?
    let hasPlace: Bool
    let close: () -> Void
    let select: (String?) -> Void
    let clearPlace: () -> Void
    @State private var adding = false
    @State private var label = ""
    @State private var warning: String?

    var body: some View {
        let counts = Dictionary(grouping: store.state.records) { store.state.category($0.item.record?.categoryID)?.key ?? "" }
        VStack(spacing: 0) {
            LedgerSheetHeader(title: "筛选", close: close)
            ScrollView {
                VStack(alignment: .leading, spacing: Space.m) {
                    if hasPlace {
                        ChoiceGroup {
                            ChoiceRow(label: "清除地点筛选", symbol: "mappin.slash", tint: LedgerInk.seal, divided: false, action: clearPlace)
                        }
                    }
                    Text("品类").ledgerLabel().padding(.leading, Space.xs).padding(.top, Space.xs)
                    ChoiceGroup {
                        ChoiceRow(label: "全部", detail: "\(store.state.records.count)", active: selected == nil, divided: false) { select(nil) }
                        ChoiceRow(label: "未分类", detail: "\(counts[""]?.count ?? 0)", active: selected == "") { select("") }
                        ForEach(store.state.categories) { category in
                            ChoiceRow(label: category.name, detail: "\(counts[category.key]?.count ?? 0)",
                                active: selected == category.key) { select(category.key) }
                        }
                    }
                    ChoiceGroup {
                        ChoiceRow(label: "新增品类", symbol: "plus", tint: LedgerInk.accent, divided: false) { label = ""; adding = true }
                    }
                    if let warning { ErrorText(warning) }
                }
                .padding(.horizontal, Space.l).padding(.bottom, Space.xl)
            }
        }
        .background(LedgerInk.paper.ignoresSafeArea())
        .alert("新增品类", isPresented: $adding) {
            TextField("品类名称", text: $label)
            Button("取消", role: .cancel) {}
            Button("保存") {
                do { _ = try store.addCategory(label) } catch { warning = error.localizedDescription }
            }.disabled(label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }
}

struct LedgerDetails: View {
    let record: LedgerRecord
    let category: String?
    let close: () -> Void
    let edit: () -> Void
    let locate: () -> Void
    let delete: () -> Void
    @State private var confirmDelete = false

    var body: some View {
        let brandText = (!record.brand.isEmpty && record.brand != record.title) ? record.brand : ""
        let placeText = (!record.place.isEmpty && record.place != record.title) ? record.place : ""
        let hasReview = !record.review.isEmpty && record.review != record.title
        VStack(spacing: 0) {
            LedgerSheetHeader(title: "", cancel: "关闭", actionLabel: "编辑", close: close, action: edit)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: Space.s) {
                        let dayText = (record.day.prefix(4) == LedgerDay.today.prefix(4) ? "" : "\(record.day.prefix(4))年")
                            + LedgerDay.title(record.day) + " 周\(LedgerDay.weekday(record.day))"
                        Text([dayText, record.time].filter { !$0.isEmpty }.joined(separator: " · "))
                            .font(LedgerType.mono).foregroundStyle(LedgerInk.muted)
                        if let category { SealTag(text: category) }
                    }
                    Text(record.title).font(LedgerType.display).fixedSize(horizontal: false, vertical: true)
                        .padding(.top, Space.s)
                    if !brandText.isEmpty || !placeText.isEmpty || record.point != nil {
                        HStack(spacing: 0) {
                            if !brandText.isEmpty {
                                Text(brandText).font(.system(size: 13.5)).foregroundStyle(LedgerInk.muted)
                            }
                            if !brandText.isEmpty && (!placeText.isEmpty || record.point != nil) {
                                Text(" · ").font(.system(size: 13.5)).foregroundStyle(LedgerInk.faint)
                            }
                            if record.point != nil {
                                Button(action: locate) {
                                    HStack(spacing: 4) {
                                        CatPawView(size: 13)
                                        Text(placeText.isEmpty ? "查看地图" : placeText)
                                            .font(.system(size: 13.5)).foregroundStyle(LedgerInk.muted)
                                        Text("›").font(.system(size: 13.5)).foregroundStyle(LedgerInk.faint)
                                    }
                                    .frame(minHeight: 32).contentShape(Rectangle())
                                }.buttonStyle(.plain)
                            } else if !placeText.isEmpty {
                                Text(placeText).font(.system(size: 13.5)).foregroundStyle(LedgerInk.muted)
                            }
                        }
                        .padding(.top, 6)
                    }
                    if let score = record.score {
                        ScoreStars(score: score, size: 13).padding(.top, 10)
                    }
                    if hasReview {
                        Hairline().padding(.vertical, 20)
                        HStack(alignment: .top, spacing: 14) {
                            RoundedRectangle(cornerRadius: 1).fill(LedgerInk.rule).frame(width: 2)
                            Text(record.review).font(.system(size: 16.5)).lineSpacing(8)
                                .fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
                        }
                    }
                    Hairline().padding(.top, Space.xl).padding(.bottom, 6)
                    HStack {
                        Spacer()
                        Button(role: .destructive) { confirmDelete = true } label: {
                            Label("删除", systemImage: "trash").font(.system(size: 13))
                                .foregroundStyle(LedgerInk.seal).frame(minHeight: 44).contentShape(Rectangle())
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, Space.l + Space.xs).padding(.bottom, Space.xl)
            }
        }
        .background(LedgerInk.paper.ignoresSafeArea())
        .confirmationDialog("删除这条记录？", isPresented: $confirmDelete, titleVisibility: .visible) {
            Button("删除记录", role: .destructive, action: delete)
            Button("取消", role: .cancel) {}
        } message: { Text("删除后 5 秒内可以撤销") }
    }
}

struct LedgerConflictView: View {
    let conflict: LedgerConflict
    let close: () -> Void
    let choose: (Bool) -> Void
    var body: some View {
        let left = conflict.local.record
        let right = conflict.remote.item.record
        let fields = [("日期", left?.day, right?.day), ("时间", left?.time, right?.time),
            ("产品", left?.product, right?.product), ("品牌", left?.brand, right?.brand),
            ("地点", left?.place, right?.place), ("评价", left?.review, right?.review),
            ("评分", left?.score.map(String.init), right?.score.map(String.init))].filter { $0.1 != $0.2 }
        VStack(spacing: 0) {
            LedgerSheetHeader(title: "确认版本", close: close)
            ScrollView {
                VStack(alignment: .leading, spacing: Space.m) {
                    Text(conflict.remote.item.deleted ? "另一台设备已删除这条记录，你这边还有未同步的改动。" : "两台设备同时改了这条记录，选一个版本保留。")
                        .font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
                    HStack(spacing: Space.m) {
                        Text("本机").ledgerLabel().frame(maxWidth: .infinity, alignment: .leading)
                        Text("另一台").ledgerLabel().frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.horizontal, Space.l).padding(.top, Space.xs)
                    VStack(spacing: 0) {
                        ForEach(Array(fields.enumerated()), id: \.offset) { index, field in
                            if index > 0 { Hairline() }
                            VStack(alignment: .leading, spacing: 6) {
                                Text(field.0).font(LedgerType.caption).foregroundStyle(LedgerInk.faint)
                                HStack(alignment: .top, spacing: Space.m) {
                                    Text(field.1 ?? "—").font(LedgerType.callout).frame(maxWidth: .infinity, alignment: .leading)
                                    Text(field.2 ?? "—").font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }
                            }
                            .padding(Space.l)
                        }
                    }
                    .ledgerCard()
                    HStack(spacing: Space.s) {
                        LedgerPill(title: conflict.remote.item.deleted ? "另存我的草稿" : "用本机的", action: { choose(true) })
                        LedgerPill(title: conflict.remote.item.deleted ? "保留删除" : "用另一台的", prominent: false,
                            action: { choose(false) })
                    }
                    .padding(.top, Space.xs)
                }
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Space.l).padding(.bottom, Space.xl)
            }
        }
        .background(LedgerInk.paper.ignoresSafeArea())
    }
}
