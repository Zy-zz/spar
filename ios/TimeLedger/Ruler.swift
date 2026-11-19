import SwiftUI

struct TimeRail: View {
    let day: String
    let marked: Set<String>
    let select: (String) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var travel: CGFloat = 0
    @State private var settleID = UUID()
    private let step: CGFloat = 44
    private var displacement: Int { Int((travel / step).rounded()) }
    private var remainder: CGFloat { travel - CGFloat(displacement) * step }
    private var activeDay: String { LedgerDay.shift(day, by: displacement) }

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .top, spacing: 2) {
                Menu {
                    Button("上周") { jump(LedgerDay.preceding(day, month: false, available: Array(marked))) }
                    Button("上月") { jump(LedgerDay.preceding(day, month: true, available: Array(marked))) }
                } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 4) {
                            Text(LedgerDay.title(activeDay)).font(.system(size: 16, weight: .semibold)).lineLimit(1)
                            Image(systemName: "chevron.down").font(.system(size: 9)).foregroundStyle(LedgerInk.muted)
                        }
                        Text("\(activeDay.prefix(4)) · 星期\(LedgerDay.weekday(activeDay))")
                            .font(.system(size: 11)).foregroundStyle(LedgerInk.muted).lineLimit(1)
                    }.frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
                }
                .foregroundStyle(LedgerInk.ink)
                .accessibilityLabel("\(LedgerDay.title(activeDay))，快捷跳转")
                LedgerIcon(symbol: "arrow.up.to.line", label: "回到今天", size: 15, tint: LedgerInk.muted) { jump(LedgerDay.today) }
            }.frame(width: 142)
            ZStack(alignment: .topLeading) {
                ForEach(-5...5, id: \.self) { index in
                    let tick = LedgerDay.shift(activeDay, by: -index)
                    let distance = abs(CGFloat(index) + remainder / step)
                    let length = max(9, 52 - distance * 12)
                    Button {
                        settle(displacement - index)
                    } label: {
                        HStack(spacing: 0) {
                            ZStack(alignment: .leading) {
                                Rectangle()
                                    .fill(index == 0 ? LedgerInk.ink : LedgerInk.muted.opacity(0.63))
                                    .frame(width: length, height: index == 0 ? 4 : 2)
                                Rectangle().fill(LedgerInk.muted.opacity(0.38)).frame(width: 8, height: 1).offset(y: 21)
                            }.frame(width: 64, height: step, alignment: .leading)
                            Text("\(Int(tick.suffix(2)) ?? 0)")
                                .font(.system(size: index == 0 ? 17 : 14, weight: index == 0 ? .semibold : .regular))
                                .monospacedDigit().foregroundStyle(index == 0 ? LedgerInk.ink : LedgerInk.muted)
                            if marked.contains(tick) {
                                Circle().fill(LedgerInk.accent).frame(width: 3, height: 3).padding(.leading, 6)
                            }
                            Spacer(minLength: 0)
                        }.contentShape(Rectangle())
                    }.buttonStyle(.plain)
                        .accessibilityLabel(LedgerDay.title(tick))
                        .accessibilityAddTraits(index == 0 ? .isSelected : [])
                        .accessibilityHidden(abs(index) > 3)
                        .offset(y: CGFloat(index + 3) * step + remainder)
                }
            }
            .frame(width: 112, height: step * 7).clipped().contentShape(Rectangle())
            .simultaneousGesture(
                DragGesture(minimumDistance: 8).onChanged { drag in
                    settleID = UUID()
                    travel = max(-18 * step, min(18 * step, drag.translation.height))
                }.onEnded { drag in
                    let glide = max(-4 * step, min(4 * step, (drag.predictedEndTranslation.height - drag.translation.height) * 0.45))
                    settle(max(-18, min(18, Int(((travel + glide) / step).rounded()))))
                }
            )
            .accessibilityAdjustableAction { direction in
                switch direction {
                case .increment: settle(1)
                case .decrement: settle(-1)
                @unknown default: break
                }
            }
        }
        .sensoryFeedback(.selection, trigger: day)
    }

    private func settle(_ days: Int) {
        let id = UUID()
        let destination = LedgerDay.shift(day, by: days)
        settleID = id
        withAnimation(reduceMotion ? nil : .spring(response: 0.28, dampingFraction: 0.91)) {
            travel = CGFloat(days) * step
        } completion: {
            if settleID == id { jump(destination) }
        }
    }
    private func jump(_ target: String) {
        settleID = UUID()
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) { travel = 0; select(target) }
    }
}

struct LedgerWheel: View {
    let values: Range<Int>
    @Binding var selected: Int
    let label: (Int) -> String
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var position: Int?

    var body: some View {
        GeometryReader { geometry in
            ScrollView(.horizontal) {
                LazyHStack(spacing: 0) {
                    ForEach(values, id: \.self) { value in
                        Button {
                            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.25)) { position = value }
                        } label: {
                            VStack(spacing: 5) {
                                Rectangle()
                                    .fill(value == selected ? LedgerInk.accent : LedgerInk.muted.opacity(0.53))
                                    .frame(width: value == selected ? 2 : 1, height: value == selected ? 20 : 14)
                                    .frame(height: 20, alignment: .bottom)
                                Text(label(value)).font(.system(size: 12)).monospacedDigit()
                            }.foregroundStyle(value == selected ? LedgerInk.accent : LedgerInk.muted)
                                .frame(width: 44, height: 58).contentShape(Rectangle())
                        }.buttonStyle(.plain).id(value)
                            .accessibilityAddTraits(value == selected ? .isSelected : [])
                    }
                }.scrollTargetLayout()
            }
            .safeAreaPadding(.horizontal, max(0, (geometry.size.width - 44) / 2))
            .scrollIndicators(.hidden).scrollTargetBehavior(.viewAligned)
            .scrollPosition(id: $position, anchor: .center)
            .onAppear { position = selected }
            .onChange(of: position) { _, newValue in if let newValue { selected = newValue } }
        }.frame(height: 62)
    }
}
