import SwiftUI

/// Espresso Systems' sunburst, the mark in their wordmark on espressosys.com,
/// drawn from its own outline (a 323 by 323 box) so it can be filled, blurred
/// and scaled like any shape. Shown only beside what Espresso's own list says.
struct EspressoMark: Shape {
    func path(in rect: CGRect) -> Path {
        let side = min(rect.width, rect.height)
        let scale = side / 323
        let origin = CGPoint(x: rect.midX - side / 2, y: rect.midY - side / 2)
        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: origin.x + x * scale, y: origin.y + y * scale)
        }
        var p = Path()
        p.move(to: pt(203.305, 102.1))
        p.addCurve(to: pt(214.305, 103.1), control1: pt(207.105, 102.1), control2: pt(210.705, 102.5))
        p.addLine(to: pt(214.305, 10.0996))
        p.addLine(to: pt(192.305, 10.0996))
        p.addLine(to: pt(192.305, 103.2))
        p.addCurve(to: pt(203.305, 102.1), control1: pt(195.805, 102.5), control2: pt(199.505, 102.1))
        p.closeSubpath()

        p.move(to: pt(170.303, 112.1))
        p.addLine(to: pt(80.6031, 20))
        p.addLine(to: pt(62.2031, 38.4))
        p.addLine(to: pt(154.303, 128.2))
        p.addCurve(to: pt(170.303, 112.1), control1: pt(158.603, 121.9), control2: pt(164.003, 116.4))
        p.closeSubpath()

        p.move(to: pt(154.105, 128.5))
        p.addLine(to: pt(25.0047, 72.0996))
        p.addLine(to: pt(14.3047, 97.9996))
        p.addLine(to: pt(145.405, 149.4))
        p.addCurve(to: pt(154.105, 128.5), control1: pt(147.005, 141.8), control2: pt(150.005, 134.7))
        p.closeSubpath()

        p.move(to: pt(260.603, 147.2))
        p.addLine(to: pt(312.503, 124.5))
        p.addLine(to: pt(306.403, 109.7))
        p.addLine(to: pt(253.703, 130.4))
        p.addCurve(to: pt(260.603, 147.2), control1: pt(256.803, 135.5), control2: pt(259.103, 141.2))
        p.closeSubpath()

        p.move(to: pt(235.205, 111.5))
        p.addLine(to: pt(264.105, 40.4998))
        p.addLine(to: pt(245.605, 32.7998))
        p.addLine(to: pt(215.805, 103.4))
        p.addCurve(to: pt(235.205, 111.5), control1: pt(222.805, 105), control2: pt(229.305, 107.7))
        p.closeSubpath()

        p.move(to: pt(251.302, 126.9))
        p.addLine(to: pt(296.102, 80.9002))
        p.addLine(to: pt(283.402, 68.2002))
        p.addLine(to: pt(237.402, 113))
        p.addCurve(to: pt(251.302, 126.9), control1: pt(242.802, 116.9), control2: pt(247.502, 121.6))
        p.closeSubpath()

        p.move(to: pt(191.505, 103.3))
        p.addLine(to: pt(149.505, 0))
        p.addLine(to: pt(127.305, 9.2))
        p.addLine(to: pt(170.605, 111.9))
        p.addCurve(to: pt(191.505, 103.3), control1: pt(176.905, 107.8), control2: pt(183.905, 104.8))
        p.closeSubpath()

        p.move(to: pt(203.305, 220.1))
        p.addCurve(to: pt(192.305, 219.1), control1: pt(199.505, 220.1), control2: pt(195.905, 219.7))
        p.addLine(to: pt(192.305, 312.4))
        p.addLine(to: pt(214.305, 312.4))
        p.addLine(to: pt(214.305, 219.1))
        p.addCurve(to: pt(203.305, 220.1), control1: pt(210.705, 219.7), control2: pt(207.005, 220.1))
        p.closeSubpath()

        p.move(to: pt(215.805, 218.8))
        p.addLine(to: pt(245.705, 289.6))
        p.addLine(to: pt(264.205, 281.9))
        p.addLine(to: pt(235.305, 210.7))
        p.addCurve(to: pt(215.805, 218.8), control1: pt(229.305, 214.5), control2: pt(222.805, 217.3))
        p.closeSubpath()

        p.move(to: pt(237.402, 209.2))
        p.addLine(to: pt(283.502, 254.1))
        p.addLine(to: pt(296.202, 241.4))
        p.addLine(to: pt(251.302, 195.3))
        p.addCurve(to: pt(237.402, 209.2), control1: pt(247.502, 200.7), control2: pt(242.802, 205.4))
        p.closeSubpath()

        p.move(to: pt(145.403, 172.8))
        p.addLine(to: pt(14.2031, 224.3))
        p.addLine(to: pt(24.9031, 250.2))
        p.addLine(to: pt(154.103, 193.8))
        p.addCurve(to: pt(145.403, 172.8), control1: pt(150.003, 187.5), control2: pt(147.003, 180.4))
        p.closeSubpath()

        p.move(to: pt(170.705, 210.3))
        p.addLine(to: pt(127.305, 313.2))
        p.addLine(to: pt(149.505, 322.4))
        p.addLine(to: pt(191.605, 218.9))
        p.addCurve(to: pt(170.705, 210.3), control1: pt(183.905, 217.4), control2: pt(176.905, 214.4))
        p.closeSubpath()

        p.move(to: pt(154.304, 194))
        p.addLine(to: pt(62.0039, 284))
        p.addLine(to: pt(80.4039, 302.4))
        p.addLine(to: pt(170.304, 210.1))
        p.addCurve(to: pt(154.304, 194), control1: pt(164.004, 205.8), control2: pt(158.604, 200.4))
        p.closeSubpath()

        p.move(to: pt(315.602, 168.2))
        p.addLine(to: pt(0.101562, 176))
        p.addLine(to: pt(0.101562, 146))
        p.addLine(to: pt(315.702, 154.2))
        p.addLine(to: pt(315.602, 168.2))
        p.closeSubpath()

        return p
    }
}
