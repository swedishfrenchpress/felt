import SwiftUI
import UIKit

extension View {
    /// Replaces the navigation back button, which iOS 26 draws on Liquid
    /// Glass, with a bare chevron standing on the canvas like felt's other
    /// toolbar icons. The edge swipe back still works while it shows.
    /// Pass `false` to hide the back control altogether, for a step that must
    /// not be left halfway.
    func bareBackButton(_ isShown: Bool = true) -> some View {
        modifier(BareBackButton(isShown: isShown))
    }
}

private struct BareBackButton: ViewModifier {
    let isShown: Bool
    @Environment(\.dismiss) private var dismiss

    func body(content: Content) -> some View {
        content
            .navigationBarBackButtonHidden(true)
            .toolbar {
                if isShown {
                    ToolbarItem(placement: .topBarLeading) {
                        Button {
                            dismiss()
                        } label: {
                            Image(systemName: "chevron.backward")
                                .font(.body.weight(.semibold))
                                .toolbarIconTapTarget()
                        }
                        .accessibilityLabel("Back")
                        .accessibilityIdentifier("nav-back")
                    }
                    .withoutSharedBackground()
                }
            }
            .background(SwipeBackEnabler(isEnabled: isShown).frame(width: 0, height: 0))
    }
}

/// Hiding the system back button also turns off the edge swipe back. This
/// marks the page it sits in so the swipe works there again; pages that are
/// not marked keep UIKit's own rule.
private struct SwipeBackEnabler: UIViewControllerRepresentable {
    let isEnabled: Bool

    func makeUIViewController(context: Context) -> Marker { Marker() }

    func updateUIViewController(_ marker: Marker, context: Context) {
        marker.isEnabled = isEnabled
        marker.register()
    }

    final class Marker: UIViewController {
        var isEnabled = true

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            register()
        }

        func register() {
            // The page is the ancestor the navigation controller holds.
            var page: UIViewController = self
            while let parent = page.parent, !(parent is UINavigationController) {
                page = parent
            }
            guard let navigation = page.parent as? UINavigationController else { return }
            let pages = SwipeBackPages.installed(on: navigation)
            if isEnabled {
                pages.swipeable.add(page)
            } else {
                pages.swipeable.remove(page)
            }
        }
    }
}

/// The pages of one navigation controller where the swipe back is allowed,
/// and the delegates standing in front of its pop gestures: the edge swipe,
/// and from iOS 26 the swipe from anywhere on the content.
private final class SwipeBackPages {
    private static var key: UInt8 = 0

    let swipeable = NSHashTable<UIViewController>.weakObjects()
    private var delegates: [SwipeBackDelegate] = []

    static func installed(on navigation: UINavigationController) -> SwipeBackPages {
        if let existing = objc_getAssociatedObject(navigation, &key) as? SwipeBackPages {
            return existing
        }
        let pages = SwipeBackPages()
        var gestures = [navigation.interactivePopGestureRecognizer]
        if #available(iOS 26, *) {
            gestures.append(navigation.interactiveContentPopGestureRecognizer)
        }
        for case let gesture? in gestures {
            let delegate = SwipeBackDelegate(pages: pages, navigation: navigation, original: gesture.delegate)
            // A gesture holds its delegate weakly; these pages keep it, and
            // the navigation controller keeps the pages.
            pages.delegates.append(delegate)
            gesture.delegate = delegate
        }
        objc_setAssociatedObject(navigation, &key, pages, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        return pages
    }
}

/// Stands in front of UIKit's own pop-gesture delegate. UIKit's delegate
/// refuses the swipe on any page that hides the system back button, through a
/// private check this does not pass on; in its place the swipe is allowed on
/// marked pages and refused on other pages that hide the back button. The
/// public questions (which gestures wait for which) still go to UIKit.
private final class SwipeBackDelegate: NSObject, UIGestureRecognizerDelegate {
    private unowned let pages: SwipeBackPages
    private weak var navigation: UINavigationController?
    private weak var original: UIGestureRecognizerDelegate?

    init(pages: SwipeBackPages, navigation: UINavigationController, original: UIGestureRecognizerDelegate?) {
        self.pages = pages
        self.navigation = navigation
        self.original = original
    }

    func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
        guard let navigation, navigation.viewControllers.count > 1,
              let top = navigation.topViewController else { return false }
        if pages.swipeable.contains(top) { return true }
        if top.navigationItem.hidesBackButton { return false }
        return original?.gestureRecognizerShouldBegin?(gesture) ?? true
    }

    override func responds(to selector: Selector!) -> Bool {
        if super.responds(to: selector) { return true }
        if NSStringFromSelector(selector).hasPrefix("_") { return false }
        return original?.responds(to: selector) ?? false
    }

    override func forwardingTarget(for selector: Selector!) -> Any? {
        original
    }
}
