import SwiftUI
import UIKit

// MARK: - Color tokens (see DESIGN.md)

enum LedgerInk {
    private static func color(_ light: UInt32, _ dark: UInt32, alpha: (Double, Double) = (1, 1)) -> Color {
        Color(uiColor: UIColor { traits in
            let isDark = traits.userInterfaceStyle == .dark
            let value = isDark ? dark : light
            return UIColor(red: Double((value >> 16) & 255) / 255, green: Double((value >> 8) & 255) / 255,
                blue: Double(value & 255) / 255, alpha: isDark ? alpha.1 : alpha.0)
        })
    }
    static let paper = color(0xF6F3EC, 0x121213)
    static let card = color(0xFDFBF7, 0x1B1B1E)
    static let field = color(0xECE8DF, 0x252529)
    static let ink = color(0x181715, 0xF2EFE9)
    static let muted = color(0x6B6860, 0x9E9B94)
    static let faint = color(0xA39E93, 0x66635D)
    static let rule = color(0xDDD7CB, 0x2D2C31)
    static let accent = color(0x1D3A8A, 0x9BB4FF)
    static let seal = color(0xB83B28, 0xFF8A75)
    static let sealSoft = color(0xB83B28, 0xFF8A75, alpha: (0.12, 0.16))
    static let paw = color(0xE87A90, 0xF497AA)
    static let pawSelected = color(0xD14767, 0xF26D8A)
    static let onInk = paper
    /// Accent that stays readable on an `ink` surface (toast action).
    static let accentOnInk = color(0x9BB4FF, 0x1D3A8A)
    static let shadow = color(0x181715, 0x000000, alpha: (0.14, 0.42))
}

// MARK: - Type tokens

enum LedgerType {
    static let display = Font.system(size: 32, weight: .semibold, design: .serif)
    static let numeral = Font.system(size: 30, weight: .regular, design: .serif)
    static let title = Font.system(size: 24, weight: .semibold, design: .serif)
    static let heading = Font.system(size: 17, weight: .semibold)
    static let headline = Font.system(size: 16, weight: .semibold)
    static let catalogueTitle = Font.system(size: 16, weight: .semibold, design: .serif)
    static let body = Font.system(size: 15)
    static let callout = Font.system(size: 14)
    static let caption = Font.system(size: 12)
    static let label = Font.system(size: 11, weight: .semibold)
    static let mono = Font.system(size: 12, weight: .medium).monospacedDigit()
}

enum Space {
    static let xs: CGFloat = 4
    static let s: CGFloat = 8
    static let m: CGFloat = 12
    static let l: CGFloat = 16
    static let xl: CGFloat = 24
    static let xxl: CGFloat = 32
}

enum Radius {
    static let chop: CGFloat = 3
    static let plaque: CGFloat = 6
    static let sm: CGFloat = 8
    static let md: CGFloat = 14
    static let lg: CGFloat = 22
}

extension View {
    /// Floating elevation; only for overlays (FAB, toast, map controls, callouts).
    func ledgerFloat() -> some View {
        shadow(color: LedgerInk.shadow, radius: 9, y: 6)
    }
    /// Card surface with hairline border.
    func ledgerCard(radius: CGFloat = Radius.md) -> some View {
        background(LedgerInk.card, in: RoundedRectangle(cornerRadius: radius, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: radius, style: .continuous).strokeBorder(LedgerInk.rule, lineWidth: 1))
    }
    /// Small uppercase-ish section label.
    func ledgerLabel() -> some View {
        font(LedgerType.label).tracking(1).foregroundStyle(LedgerInk.muted)
    }
}

struct Hairline: View {
    var vertical = false
    var body: some View {
        Rectangle().fill(LedgerInk.rule)
            .frame(width: vertical ? 1 : nil, height: vertical ? nil : 0.5)
    }
}

// MARK: - Components

struct LedgerIcon: View {
    enum Style { case plain, filled, floating }
    let symbol: String
    let label: String
    var size: CGFloat = 16
    var tint = LedgerInk.ink
    var style: Style = .filled
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: size, weight: .medium))
                .foregroundStyle(tint)
                .frame(width: 36, height: 36)
                .background {
                    switch style {
                    case .plain: Color.clear
                    case .filled: Circle().fill(LedgerInk.field)
                    case .floating: Circle().fill(LedgerInk.card).ledgerFloat()
                    }
                }
                .frame(width: 44, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(LedgerPress()).accessibilityLabel(label)
    }
}

struct LedgerPress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .opacity(configuration.isPressed ? 0.75 : 1)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}

/// Ink pill: primary action.
struct LedgerPill: View {
    let title: String
    var symbol: String?
    var prominent = true
    var tint: Color?
    let action: () -> Void
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        Button(action: action) {
            HStack(spacing: Space.xs + 2) {
                if let symbol { Image(systemName: symbol).font(.system(size: 13, weight: .semibold)) }
                Text(title).font(.system(size: 14, weight: .semibold))
            }
            .foregroundStyle(prominent ? LedgerInk.onInk : (tint ?? LedgerInk.ink))
            .padding(.horizontal, Space.l).frame(minHeight: 36)
            .background(Capsule().fill(prominent ? (tint ?? LedgerInk.ink) : LedgerInk.field))
            .opacity(enabled ? 1 : 0.38)
            .frame(minHeight: 44).contentShape(Capsule())
        }
        .buttonStyle(LedgerPress())
    }
}

struct LedgerChip: View {
    let title: String
    let symbol: String
    var filled = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: symbol).font(.system(size: 11, weight: .semibold))
                Text(title).font(LedgerType.caption.weight(.medium)).lineLimit(1).truncationMode(.tail)
            }
            .foregroundStyle(filled ? LedgerInk.ink : LedgerInk.muted)
            .padding(.horizontal, Space.m).frame(height: 32)
            .background(Capsule().fill(LedgerInk.field))
            .frame(minHeight: 44).contentShape(Capsule())
        }
        .buttonStyle(LedgerPress())
    }
}

struct SealTag: View {
    let text: String
    var body: some View {
        Text(text).font(.system(size: 10, weight: .semibold)).tracking(0.5).lineLimit(1)
            .foregroundStyle(LedgerInk.seal)
            .padding(.horizontal, 6).padding(.vertical, 1.5)
            .background(LedgerInk.sealSoft, in: RoundedRectangle(cornerRadius: Radius.chop, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: Radius.chop, style: .continuous)
                .strokeBorder(LedgerInk.seal.opacity(0.35), lineWidth: 0.5))
    }
}

struct CatPawView: View {
    var size: CGFloat = 14
    var color = LedgerInk.paw

    var body: some View {
        Canvas { ctx, dim in
            let w = dim.width / 24
            var main = Path()
            main.move(to: CGPoint(x: 12 * w, y: 11.2 * w))
            main.addCurve(to: CGPoint(x: 18.6 * w, y: 17.7 * w),
                control1: CGPoint(x: 15.8 * w, y: 11.2 * w), control2: CGPoint(x: 18.8 * w, y: 14.2 * w))
            main.addCurve(to: CGPoint(x: 13.7 * w, y: 20.6 * w),
                control1: CGPoint(x: 18.4 * w, y: 20.2 * w), control2: CGPoint(x: 15.8 * w, y: 21.2 * w))
            main.addCurve(to: CGPoint(x: 10.3 * w, y: 20.6 * w),
                control1: CGPoint(x: 12.6 * w, y: 20.3 * w), control2: CGPoint(x: 11.4 * w, y: 20.3 * w))
            main.addCurve(to: CGPoint(x: 5.4 * w, y: 17.7 * w),
                control1: CGPoint(x: 8.2 * w, y: 21.2 * w), control2: CGPoint(x: 5.6 * w, y: 20.2 * w))
            main.addCurve(to: CGPoint(x: 12 * w, y: 11.2 * w),
                control1: CGPoint(x: 5.2 * w, y: 14.2 * w), control2: CGPoint(x: 8.2 * w, y: 11.2 * w))
            main.closeSubpath()
            ctx.fill(main, with: .color(color))

            let toes: [(CGFloat, CGFloat, Double)] = [
                (5.2, 10.2, -24), (9.4, 6.7, -9), (14.6, 6.7, 9), (18.8, 10.2, 24)
            ]
            for (cx, cy, deg) in toes {
                ctx.drawLayer { layer in
                    layer.translateBy(x: cx * w, y: cy * w)
                    layer.rotate(by: .degrees(deg))
                    let rect = CGRect(x: -2.15 * w, y: -2.85 * w, width: 4.3 * w, height: 5.7 * w)
                    layer.fill(Path(ellipseIn: rect), with: .color(color))
                }
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

struct ScoreStars: View {
    let score: Int
    var size: CGFloat = 10
    var body: some View {
        HStack(spacing: 1.5) {
            ForEach(1...5, id: \.self) { value in
                Image(systemName: value <= score ? "star.fill" : "star")
                    .font(.system(size: size, weight: .semibold))
                    .foregroundStyle(value <= score ? LedgerInk.seal : LedgerInk.faint)
            }
        }
        .accessibilityElement(children: .ignore).accessibilityLabel("\(score) 分")
    }
}

struct LedgerSheetHeader: View {
    let title: String
    var cancel = "返回"
    var actionLabel: String?
    let close: () -> Void
    var action: (() -> Void)?

    var body: some View {
        ZStack {
            Text(title).font(LedgerType.heading).lineLimit(1).padding(.horizontal, 92)
            HStack {
                Button(cancel, action: close).font(LedgerType.callout).foregroundStyle(LedgerInk.muted)
                    .frame(minWidth: 44, minHeight: 44, alignment: .leading)
                Spacer()
                if let actionLabel, let action {
                    LedgerPill(title: actionLabel, action: action)
                }
            }.padding(.horizontal, Space.l)
        }
        .frame(height: 56).padding(.top, Space.xs)
    }
}

/// Rounded card group; rows draw their own inset hairline via `ChoiceRow(divided:)`.
struct ChoiceGroup<Content: View>: View {
    @ViewBuilder let content: Content
    var body: some View {
        VStack(spacing: 0) { content }
            .clipShape(RoundedRectangle(cornerRadius: Radius.md, style: .continuous))
            .ledgerCard()
    }
}

struct ChoiceRow: View {
    let label: String
    var detail: String?
    var symbol: String?
    var active = false
    var tint = LedgerInk.ink
    /// Draw a hairline above this row (all rows but the first in a group).
    var divided = true
    let action: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            if divided { Hairline().padding(.leading, Space.l) }
            button
        }
    }

    private var button: some View {
        Button(action: action) {
            HStack(spacing: Space.m) {
                if let symbol {
                    Image(systemName: symbol).font(.system(size: 14, weight: .medium)).foregroundStyle(tint)
                        .frame(width: 20)
                }
                Text(label).font(LedgerType.callout).foregroundStyle(tint).lineLimit(1)
                Spacer(minLength: Space.s)
                if let detail { Text(detail).font(LedgerType.mono).foregroundStyle(LedgerInk.faint) }
                if active {
                    Image(systemName: "checkmark").font(.system(size: 13, weight: .bold)).foregroundStyle(LedgerInk.accent)
                }
            }
            .frame(minHeight: 50).padding(.horizontal, Space.l).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

struct LedgerToast: View {
    let text: String
    let actionLabel: String
    let action: () -> Void

    var body: some View {
        HStack(spacing: Space.m) {
            Image(systemName: "trash").font(.system(size: 13, weight: .medium))
            Text(text).font(LedgerType.callout)
            Spacer(minLength: Space.s)
            Button(actionLabel, action: action).font(.system(size: 14, weight: .semibold))
                .foregroundStyle(LedgerInk.accentOnInk).frame(minHeight: 44)
        }
        .foregroundStyle(LedgerInk.onInk)
        .padding(.leading, Space.l + 2).padding(.trailing, Space.l)
        .background(Capsule().fill(LedgerInk.ink))
        .ledgerFloat()
    }
}

struct ErrorText: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Label(text, systemImage: "exclamationmark.circle").font(LedgerType.caption).foregroundStyle(LedgerInk.seal)
    }
}

struct SparWordmark: View {
    var size: CGFloat = 23

    var body: some View {
        HStack(spacing: -0.4) {
            Text("Sp")
            Text("a")
                .overlay(alignment: .top) {
                    Circle()
                        .strokeBorder(LedgerInk.paw, lineWidth: max(1.3, size * 0.068))
                        .frame(width: size * 0.24, height: size * 0.24)
                        .offset(y: size * 0.09)
                }
            Text("r")
        }
        .font(.system(size: size, weight: .semibold, design: .serif))
        .foregroundStyle(LedgerInk.ink)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Spår")
    }
}
