import SwiftUI

/// Blockstream's explorer mark (from Blockstream/esplora's `dark-logo-icon.svg`,
/// a 44 by 45 box), drawn as pure SwiftUI shapes so it can be filled, tinted,
/// blurred, and rotated smoothly like `EspressoMark`.
struct BlockstreamMark: Shape {
    func path(in rect: CGRect) -> Path {
        var p = Path()
        p.addPath(BlockstreamMarkLowerArc().path(in: rect))
        p.addPath(BlockstreamMarkUpperArc().path(in: rect))
        p.addPath(BlockstreamMarkPointer().path(in: rect))
        return p
    }
}

/// Lower-right arc of Blockstream's mark.
struct BlockstreamMarkLowerArc: Shape {
    func path(in rect: CGRect) -> Path {
        BlockstreamMarkGeometry.scaled(in: rect) { p, pt in
            p.move(to: pt(32.5554, 33.5868))
            p.addCurve(to: pt(23.5761, 37.9411), control1: pt(30.0384, 36.1238), control2: pt(26.8595, 37.5723))
            p.addLine(to: pt(20.4756, 44.8236))
            p.addCurve(to: pt(37.3456, 38.4151), control1: pt(26.5286, 45.2099), control2: pt(32.7209, 43.0766))
            p.addCurve(to: pt(38.6607, 8.6814), control1: pt(45.4278, 30.2684), control2: pt(45.8633, 17.346))
            p.addLine(to: pt(33.8444, 13.5361))
            p.addCurve(to: pt(32.5554, 33.5956), control1: pt(38.4081, 19.5056), control2: pt(37.9813, 28.1264))
            p.closeSubpath()
        }
    }
}

/// Upper-left Liquid-teal arc of Blockstream's mark.
struct BlockstreamMarkUpperArc: Shape {
    func path(in rect: CGRect) -> Path {
        BlockstreamMarkGeometry.scaled(in: rect) { p, pt in
            p.move(to: pt(7.11552, 19.5319))
            p.addCurve(to: pt(11.1741, 12.0436), control1: pt(7.71646, 16.7842), control2: pt(9.06641, 14.1769))
            p.addCurve(to: pt(31.2752, 10.9024), control1: pt(16.6609, 6.51301), control2: pt(25.3529, 6.13552))
            p.addLine(to: pt(36.0827, 6.05651))
            p.addCurve(to: pt(6.39265, 7.22409), control1: pt(27.4953, -1.37034), control2: pt(14.5359, -0.984068))
            p.addCurve(to: pt(0, 22.227), control1: pt(2.27313, 11.3764), control2: pt(0.148059, 16.7754))
            p.addLine(to: pt(7.11552, 19.5407))
            p.closeSubpath()
        }
    }
}

/// Center geometric pointer shard of Blockstream's mark.
struct BlockstreamMarkPointer: Shape {
    func path(in rect: CGRect) -> Path {
        BlockstreamMarkGeometry.scaled(in: rect) { p, pt in
            p.move(to: pt(1.4458, 26.3883))
            p.addLine(to: pt(13.1163, 30.2508))
            p.addLine(to: pt(16.2952, 42.9274))
            p.addLine(to: pt(27.3996, 17.425))
            p.closeSubpath()
        }
    }
}

private enum BlockstreamMarkGeometry {
    static func scaled(in rect: CGRect, draw: (inout Path, (CGFloat, CGFloat) -> CGPoint) -> Void) -> Path {
        let side = min(rect.width, rect.height)
        let scale = side / 45
        let origin = CGPoint(x: rect.midX - (44 * scale) / 2, y: rect.midY - (45 * scale) / 2)
        var p = Path()
        draw(&p) { x, y in CGPoint(x: origin.x + x * scale, y: origin.y + y * scale) }
        return p
    }
}

/// Blockstream's brand colours (Blueprint cyan `#00C3FF`, deep `#1187C1`, Liquid
/// teal `#22E1C9`), scoped strictly to Blockstream's own verification section —
/// mirroring `EspressoPalette` in `EspressoCheckSection.swift`.
enum BlockstreamPalette {
    /// Primary Blockstream Blue (`#00C3FF` in dark, deepened slightly for light-mode contrast).
    static let blue = dynamic(light: (0, 152, 209), dark: (0, 195, 255))
    /// Light cyan halo (`#7EE0FF`) for the blurred glow behind the card.
    static let cyan = dynamic(light: (62, 205, 255), dark: (126, 224, 255))
    /// Liquid teal (`#22E1C9`) for the upper arc accent.
    static let teal = dynamic(light: (20, 168, 150), dark: (34, 225, 201))
    /// Secondary deep blue (`#1187C1`) for the crisp inner mark silhouette.
    static let deep = dynamic(light: (17, 135, 193), dark: (64, 184, 238))
    /// Subtle ice tint on the expanded card once verified (sibling of `EspressoPalette.cream`).
    static let ice = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0 / 255, green: 195 / 255, blue: 255 / 255, alpha: 0.08)
            : UIColor(red: 239 / 255, green: 251 / 255, blue: 255 / 255, alpha: 1)
    })

    private static func dynamic(light: (CGFloat, CGFloat, CGFloat), dark: (CGFloat, CGFloat, CGFloat)) -> Color {
        Color(UIColor { traits in
            let c = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: c.0 / 255, green: c.1 / 255, blue: c.2 / 255, alpha: 1)
        })
    }
}
