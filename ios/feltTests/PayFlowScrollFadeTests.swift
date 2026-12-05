import CoreGraphics
import XCTest
@testable import felt

/// `PayFlowBottomScrollFade.fadeBand`: the scroll-fade calculation used before
/// iOS 26, where the review's details run on under its button.
final class PayFlowScrollFadeTests: XCTestCase {
    func testPayFlowBottomScrollFadeBandClampsBetweenZeroAndFadeBand() {
        let band = ScrollFadeMetrics.band

        // Content fits without scrolling: no fade.
        XCTAssertEqual(
            PayFlowBottomScrollFade.fadeBand(
                contentOffsetY: 0,
                containerHeight: 600,
                contentHeight: 500,
                bottomInset: 0
            ),
            0
        )

        // Plenty of content below the viewport: full fade band.
        XCTAssertEqual(
            PayFlowBottomScrollFade.fadeBand(
                contentOffsetY: 0,
                containerHeight: 600,
                contentHeight: 900,
                bottomInset: 0
            ),
            band
        )

        // Within the last 24 pt of scroll: shrinks smoothly with remaining distance.
        XCTAssertEqual(
            PayFlowBottomScrollFade.fadeBand(
                contentOffsetY: 290,
                containerHeight: 600,
                contentHeight: 900,
                bottomInset: 0
            ),
            10
        )

        // At exact bottom and overscrolled past bottom: zero.
        XCTAssertEqual(
            PayFlowBottomScrollFade.fadeBand(
                contentOffsetY: 300,
                containerHeight: 600,
                contentHeight: 900,
                bottomInset: 0
            ),
            0
        )
        XCTAssertEqual(
            PayFlowBottomScrollFade.fadeBand(
                contentOffsetY: 340,
                containerHeight: 600,
                contentHeight: 900,
                bottomInset: 0
            ),
            0
        )

        // Bottom content inset is included in contentBottom.
        XCTAssertEqual(
            PayFlowBottomScrollFade.fadeBand(
                contentOffsetY: 300,
                containerHeight: 600,
                contentHeight: 900,
                bottomInset: 12
            ),
            12
        )
    }
}
