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
    @State private var rate = false
    @State private var picker: FieldPicker?
    @State private var warning: String?

    private enum FieldPicker: String, Identifiable { case date, time, place, category; var id: Self { self } }

    var body: some View {
        VStack(spacing: 0) {
            LedgerSheetHeader(title: revision == nil ? "新记录" : "编辑记录", cancel: "取消",
                actionLabel: "保存", close: close, action: save)
            ScrollView {
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 4) {
                        Button { brandsVisible = false; picker = .date } label: {
                            Label(LedgerDay.title(draft.day), systemImage: "calendar")
                                .font(.system(size: 13)).frame(minHeight: 44)
                        }.buttonStyle(.plain).foregroundStyle(LedgerInk.accent)
                        Spacer(minLength: 8)
                        HStack(spacing: 0) {
                            TextField("品牌", text: Binding(get: { draft.brand }, set: {
                                draft.brand = String($0.prefix(160)); brandTouched = true; allBrands = false; brandsVisible = true
                            }))
                            .font(.system(size: 14)).multilineTextAlignment(.trailing).foregroundStyle(LedgerInk.muted)
                            LedgerIcon(symbol: "chevron.down", label: "历史品牌", size: 11, tint: LedgerInk.muted) {
                                allBrands = true; brandsVisible.toggle()
                            }
                        }.frame(maxWidth: 170)
                    }
                    .overlay(alignment: .topTrailing) {
                        let choices = Array(store.state.brands(matching: allBrands ? "" : draft.brand).prefix(7))
                        if brandsVisible && !choices.isEmpty {
                            VStack(alignment: .leading, spacing: 0) {
                                ForEach(choices, id: \.self) { brand in
                                    Button {
                                        brandTouched = true; draft.brand = brand; brandsVisible = false
                                    } label: {
                                        Text(brand).font(.system(size: 14)).lineLimit(1)
                                            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                            .padding(.horizontal, 11).contentShape(Rectangle())
                                    }.buttonStyle(.plain)
                                    if brand != choices.last { Divider() }
                                }
                            }.frame(width: 172).background(LedgerInk.field, in: RoundedRectangle(cornerRadius: 11))
                                .overlay(RoundedRectangle(cornerRadius: 11).strokeBorder(LedgerInk.rule))
                                .shadow(color: .black.opacity(0.14), radius: 8, y: 4).offset(y: 43)
                        }
                    }.zIndex(3)
                    TextField("写下产品…", text: Binding(get: { draft.product }, set: {
                        draft.product = String($0.prefix(160))
                        if !brandTouched && revision == nil { draft.brand = store.state.brand(for: draft.product) ?? "" }
                        brandsVisible = false
                    })).font(.system(size: 25, weight: .semibold)).accessibilityLabel("产品").padding(.top, 4)
                    TextField("写下感受…", text: Binding(get: { draft.review }, set: {
                        draft.review = String($0.prefix(8000)); brandsVisible = false
                    }), axis: .vertical).font(.system(size: 15)).accessibilityLabel("评价")
                        .lineLimit(2...7).padding(.top, 11)
                    if rate {
                        HStack(spacing: 0) {
                            ForEach(1...5, id: \.self) { value in
                                LedgerIcon(symbol: value <= (draft.score ?? 0) ? "star.fill" : "star",
                                    label: "\(value) 分", size: 18, tint: LedgerInk.accent) { draft.score = value; rate = false }
                            }
                            if draft.score != nil { Button("清除") { draft.score = nil; rate = false }.font(.caption) }
                        }
                    } else {
                        Button { rate = true; brandsVisible = false } label: {
                            Label(draft.score.map { "\($0) / 5" } ?? "评分", systemImage: draft.score == nil ? "star" : "star.fill")
                                .font(.system(size: 13)).frame(minHeight: 42)
                        }.buttonStyle(.plain).foregroundStyle(LedgerInk.muted)
                    }
                    Rectangle().fill(LedgerInk.rule).frame(height: 1 / 3)
                    HStack(spacing: 12) {
                        chip(draft.place.isEmpty ? (draft.point == nil ? "地点" : "已落点") : draft.place, "mappin", .place)
                        chip(store.state.category(draft.categoryID)?.name ?? "品类", "tag", .category)
                        chip(draft.time.isEmpty ? "时间" : draft.time, "clock", .time)
                    }
                }
                .padding(.horizontal, 14).padding(.vertical, 4)
                .background(LedgerInk.field.opacity(0.75), in: RoundedRectangle(cornerRadius: 14))
                .padding(.horizontal, 14)
                if let warning { Text(warning).font(.footnote).foregroundStyle(.red).padding(16) }
            }.scrollDismissesKeyboard(.interactively).scrollIndicators(.hidden)
        }.background(LedgerInk.paper.ignoresSafeArea())
            .sheet(item: $picker) { field in
                switch field {
                case .date:
                    LedgerDatePicker(day: draft.day, close: { picker = nil }) { draft.day = $0; picker = nil }
                        .presentationDetents([.height(245)])
                case .time:
                    LedgerTimePicker(time: draft.time, close: { picker = nil }) { draft.time = $0; picker = nil }
                        .presentationDetents([.height(350)])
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
    }

    private func save() {
        do {
            if try store.save(draft, revision: revision) { saved(draft.id) }
            else { warning = "至少写下一项再保存" }
        } catch { warning = error.localizedDescription }
    }

    private func chip(_ label: String, _ symbol: String, _ field: FieldPicker) -> some View {
        Button { brandsVisible = false; picker = field } label: {
            Label(String(label.prefix(7)), systemImage: symbol).font(.system(size: 12))
                .lineLimit(1).frame(minHeight: 44).contentShape(Rectangle())
        }.buttonStyle(.plain).foregroundStyle(LedgerInk.muted)
    }
}

private struct LedgerDatePicker: View {
    @State private var selected: Int
    let close: () -> Void
    let save: (String) -> Void
    init(day: String, close: @escaping () -> Void, save: @escaping (String) -> Void) {
        selected = Int(LedgerDay.date(day).timeIntervalSince1970 / 86400)
        self.close = close; self.save = save
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            LedgerSheetHeader(title: "日期", cancel: "取消", actionLabel: "完成", close: close, action: { save(key(selected)) })
            Text(LedgerDay.title(key(selected))).font(.title2.weight(.semibold)).padding(.horizontal, 17)
            LedgerWheel(values: -27000..<54000, selected: $selected) { String(key($0).suffix(2)) }
            Spacer(minLength: 0)
        }.background(LedgerInk.paper.ignoresSafeArea())
    }
    private func key(_ day: Int) -> String { LedgerDay.key(Date(timeIntervalSince1970: Double(day) * 86400)) }
}

private struct LedgerTimePicker: View {
    @State private var hour: Int
    @State private var minute: Int
    let close: () -> Void
    let save: (String) -> Void
    init(time: String, close: @escaping () -> Void, save: @escaping (String) -> Void) {
        let pieces = time.split(separator: ":").compactMap { Int($0) }
        hour = pieces.first ?? 12; minute = pieces.last ?? 0
        self.close = close; self.save = save
    }
    private var label: String { String(format: "%02d:%02d", hour, minute) }
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            LedgerSheetHeader(title: "时间", cancel: "取消", actionLabel: "完成", close: close, action: { save(label) })
            Text(label).font(.system(size: 35, weight: .semibold)).monospacedDigit().padding(.horizontal, 17)
            Text("小时").font(.caption).foregroundStyle(LedgerInk.muted).padding(.horizontal, 17)
            LedgerWheel(values: 0..<24, selected: $hour) { "\($0) 时" }
            Text("分钟").font(.caption).foregroundStyle(LedgerInk.muted).padding(.horizontal, 17)
            LedgerWheel(values: 0..<60, selected: $minute) { "\($0) 分" }
            Button("清除时间") { save("") }.font(.footnote).padding(.horizontal, 17).frame(minHeight: 38)
            Spacer(minLength: 0)
        }.background(LedgerInk.paper.ignoresSafeArea())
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
        VStack(alignment: .leading, spacing: 8) {
            LedgerSheetHeader(title: "地点", cancel: "取消", actionLabel: "完成", close: close,
                action: { save(name.trimmingCharacters(in: .whitespacesAndNewlines), point) })
            TextField("地点名称", text: Binding(get: { name }, set: { name = String($0.prefix(200)); editCount += 1 }))
                .padding(11).background(LedgerInk.field, in: RoundedRectangle(cornerRadius: 11))
            ZStack(alignment: .bottomTrailing) {
                LedgerMapSurface(dots: point.map { [LedgerMapDot(id: "chosen", point: $0, label: "·")] } ?? [],
                    focus: focus, pick: mark)
                LedgerIcon(symbol: "location", label: "获取当前位置", size: 22, action: locator.locate)
                    .padding(.trailing, 5).padding(.bottom, 16).shadow(color: LedgerInk.paper, radius: 3)
            }.clipShape(RoundedRectangle(cornerRadius: 12))
            Text(locator.warning ?? (point == nil ? "轻点地图落点，或直接输入名称" : "已落点，地点名称可修改"))
                .font(.caption).foregroundStyle(LedgerInk.muted)
            Button("清除地点") { name = ""; point = nil; lookup = nil }.font(.footnote).frame(minHeight: 40)
        }
        .padding(.horizontal, 14).background(LedgerInk.paper.ignoresSafeArea())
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
                VStack(spacing: 0) {
                    ChoiceRow(label: "未分类", active: selected == nil) { selectedCategory(nil) }
                    ForEach(store.state.categories) { category in
                        ChoiceRow(label: category.name, active: category.key == selected) { selectedCategory(category) }
                    }
                    ChoiceRow(label: "新增品类", active: false) { label = ""; adding = true }
                    if let warning { Text(warning).font(.footnote).foregroundStyle(.red) }
                }
            }
        }.background(LedgerInk.paper.ignoresSafeArea())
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
    let devices: () -> Void
    @State private var adding = false
    @State private var label = ""
    @State private var warning: String?

    var body: some View {
        let counts = Dictionary(grouping: store.state.records) { store.state.category($0.item.record?.categoryID)?.key ?? "" }
        VStack(spacing: 0) {
            LedgerSheetHeader(title: "筛选", close: close)
            ScrollView {
                VStack(spacing: 0) {
                    if hasPlace { ChoiceRow(label: "清除地点筛选", active: false, action: clearPlace) }
                    ChoiceRow(label: "全部品类  \(store.state.records.count)", active: selected == nil) { select(nil) }
                    ChoiceRow(label: "未分类  \(counts[""]?.count ?? 0)", active: selected == "") { select("") }
                    ForEach(store.state.categories) { category in
                        ChoiceRow(label: "\(category.name)  \(counts[category.key]?.count ?? 0)", active: selected == category.key) { select(category.key) }
                    }
                    ChoiceRow(label: "新增品类", active: false) { label = ""; adding = true }
                    Divider()
                    ChoiceRow(label: "设备 · \(store.status)", active: false, action: devices)
                    if let warning { Text(warning).font(.footnote).foregroundStyle(.red) }
                }
            }
        }.background(LedgerInk.paper.ignoresSafeArea())
        .alert("新增品类", isPresented: $adding) {
            TextField("品类名称", text: $label)
            Button("取消", role: .cancel) {}
            Button("保存") {
                do { _ = try store.addCategory(label) } catch { warning = error.localizedDescription }
            }.disabled(label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }
}

private struct ChoiceRow: View {
    let label: String
    let active: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack {
                Text(label).font(.subheadline)
                Spacer()
                if active { Image(systemName: "checkmark").font(.footnote).foregroundStyle(LedgerInk.accent) }
            }.frame(minHeight: 47).padding(.horizontal, 16).contentShape(Rectangle())
        }.buttonStyle(.plain)
    }
}

struct LedgerDetails: View {
    let record: LedgerRecord
    let category: String?
    let close: () -> Void
    let edit: () -> Void
    let locate: () -> Void
    let delete: () -> Void
    var body: some View {
        VStack(spacing: 0) {
            LedgerSheetHeader(title: record.title, actionLabel: "编辑", close: close, action: edit)
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    Text([LedgerDay.title(record.day), record.time, category ?? ""].filter { !$0.isEmpty }.joined(separator: " · "))
                        .font(.subheadline).foregroundStyle(LedgerInk.muted)
                    if !record.brand.isEmpty && record.brand != record.title { Text(record.brand) }
                    if !record.place.isEmpty { Text(record.place) }
                    if record.point != nil { Button("在地图中查看", action: locate) }
                    if let score = record.score { Label("\(score) / 5", systemImage: "star.fill").foregroundStyle(LedgerInk.accent) }
                    if !record.review.isEmpty { Text(record.review) }
                    Button("删除记录", role: .destructive, action: delete).padding(.top, 5)
                }.frame(maxWidth: .infinity, alignment: .leading).padding(17)
            }
        }.background(LedgerInk.paper.ignoresSafeArea())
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
                VStack(alignment: .leading, spacing: 12) {
                    if conflict.remote.item.deleted { Text("另一台设备已删除这条记录") }
                    ForEach(fields, id: \.0) { label, local, remote in
                        Text(label).font(.caption.weight(.semibold))
                        HStack(alignment: .top, spacing: 14) {
                            Text(local ?? "—").frame(maxWidth: .infinity, alignment: .leading)
                            Text(remote ?? "—").frame(maxWidth: .infinity, alignment: .leading).foregroundStyle(LedgerInk.muted)
                        }
                    }
                    Button(conflict.remote.item.deleted ? "把我的草稿另存一条" : "使用我的改动") { choose(true) }
                    Button(conflict.remote.item.deleted ? "保留删除" : "使用另一台的版本") { choose(false) }
                }.frame(maxWidth: .infinity, alignment: .leading).padding(17)
            }
        }.background(LedgerInk.paper.ignoresSafeArea())
    }
}
