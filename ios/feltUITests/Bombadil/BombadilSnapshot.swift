import Foundation
import XCTest

/// Lightweight, Codable representation of an accessibility element captured in a single
/// `XCUIElement.snapshot()` call (avoids expensive per-element IPC round trips).
struct BombadilNode: Codable, Equatable {
    let id: Int
    let parentId: Int?
    let depth: Int
    let elementTypeRaw: UInt
    let elementTypeName: String
    let identifier: String
    let label: String
    let value: String
    let title: String
    let x: Double
    let y: Double
    let width: Double
    let height: Double
    let isEnabled: Bool
    let isSelected: Bool
    let inHorizontalScrollView: Bool
    let inVerticalScrollView: Bool
    let inKeyboard: Bool
    let inTabBar: Bool
    let inNavigationBar: Bool
    let inSheet: Bool
    let inSegmentedControl: Bool
    let isInteractive: Bool
    let isText: Bool

    var frame: CGRect {
        CGRect(x: x, y: y, width: width, height: height)
    }

    var center: CGPoint {
        CGPoint(x: x + width / 2.0, y: y + height / 2.0)
    }

    var area: Double {
        max(0, width) * max(0, height)
    }

    var displayText: String {
        if !label.isEmpty { return label }
        if !title.isEmpty { return title }
        return value
    }

    var actionKey: String {
        if !identifier.isEmpty { return "\(elementTypeName)#\(identifier)" }
        let trimmed = displayText.prefix(40)
        return "\(elementTypeName):\(trimmed)"
    }
}

/// Complete captured accessibility snapshot of the app viewport at a single step.
struct BombadilViewportSnapshot {
    let timestamp: Date
    let appState: XCUIApplication.State
    let viewport: CGRect
    let nodes: [BombadilNode]
    let screenSignature: String
    let navTitle: String?
    let selectedTab: String?
    let hasKeyboard: Bool
    let hasSheetOrModal: Bool
    let hasAlert: Bool
    let extractionMs: Double

    /// Visible nodes whose frames intersect the screen viewport.
    var visibleNodes: [BombadilNode] {
        nodes.filter { node in
            node.width > 0.5 && node.height > 0.5 && node.frame.intersects(viewport)
        }
    }

    /// Enabled interactive controls inside the visible viewport (excluding keyboard keys).
    var interactiveControls: [BombadilNode] {
        visibleNodes.filter { node in
            node.isInteractive && node.isEnabled && !node.inKeyboard &&
            node.frame.midX >= viewport.minX && node.frame.midX <= viewport.maxX &&
            node.frame.midY >= viewport.minY && node.frame.midY <= viewport.maxY
        }
    }

    func ancestorIds(of nodeId: Int) -> Set<Int> {
        var result: Set<Int> = []
        var byId: [Int: Int] = [:]
        for n in nodes {
            if let p = n.parentId { byId[n.id] = p }
        }
        var current = byId[nodeId]
        while let p = current {
            result.insert(p)
            current = byId[p]
        }
        return result
    }
}

enum BombadilSnapshotExtractor {
    private static let interactiveTypes: Set<XCUIElement.ElementType> = [
        .button, .textField, .secureTextField, .searchField, .switch,
        .link, .menuButton, .popUpButton, .checkBox, .radioButton,
        .segmentedControl, .slider, .stepper, .tab
    ]

    private static let textTypes: Set<XCUIElement.ElementType> = [
        .staticText, .textView
    ]

    static func capture(app: XCUIApplication) -> BombadilViewportSnapshot {
        let start = CFAbsoluteTimeGetCurrent()
        let state = app.state
        guard state == .runningForeground else {
            return BombadilViewportSnapshot(
                timestamp: Date(),
                appState: state,
                viewport: .zero,
                nodes: [],
                screenSignature: "NOT_FOREGROUND(\(state.rawValue))",
                navTitle: nil,
                selectedTab: nil,
                hasKeyboard: false,
                hasSheetOrModal: false,
                hasAlert: false,
                extractionMs: (CFAbsoluteTimeGetCurrent() - start) * 1000
            )
        }

        let rootSnapshot: XCUIElementSnapshot
        do {
            rootSnapshot = try app.snapshot()
        } catch {
            return BombadilViewportSnapshot(
                timestamp: Date(),
                appState: app.state,
                viewport: app.frame,
                nodes: [],
                screenSignature: "SNAPSHOT_ERROR",
                navTitle: nil,
                selectedTab: nil,
                hasKeyboard: false,
                hasSheetOrModal: false,
                hasAlert: false,
                extractionMs: (CFAbsoluteTimeGetCurrent() - start) * 1000
            )
        }

        let viewport = rootSnapshot.frame.width > 1 ? rootSnapshot.frame : UIScreen.main.bounds
        var nodes: [BombadilNode] = []
        nodes.reserveCapacity(160)
        var nextId = 0

        var navTitles: [String] = []
        var selectedTab: String?
        var hasKeyboard = false
        var hasSheetOrModal = false
        var hasAlert = false
        var screenIdentifiers: [String] = []

        func walk(
            _ snap: XCUIElementSnapshot,
            parentId: Int?,
            depth: Int,
            inHorizontalScroll: Bool,
            inVerticalScroll: Bool,
            inKeyboard: Bool,
            inTabBar: Bool,
            inNavBar: Bool,
            inSheet: Bool,
            inSegmented: Bool
        ) {
            // Avoid pathological deep trees
            guard depth < 48, nodes.count < 1200 else { return }

            let type = snap.elementType
            let id = nextId
            nextId += 1

            let ident = snap.identifier
            let label = snap.label
            let title = snap.title
            let valueStr: String
            if let v = snap.value {
                valueStr = String(describing: v)
            } else {
                valueStr = ""
            }
            let frame = snap.frame

            let nowInKeyboard = inKeyboard || type == .keyboard
            let nowInTabBar = inTabBar || type == .tabBar
            let nowInNavBar = inNavBar || type == .navigationBar
            let nowInSheet = inSheet || type == .sheet || type == .popover ||
                ident == "send-to-sheet" || ident == "transaction-detail"
            let nowInSegmented = inSegmented || type == .segmentedControl

            if type == .keyboard && frame.height > 20 { hasKeyboard = true }
            if type == .alert { hasAlert = true }
            if type == .sheet || ident == "send-to-sheet" || ident == "transaction-detail" {
                hasSheetOrModal = true
            }
            if type == .navigationBar {
                if !ident.isEmpty { navTitles.append(ident) }
                else if !label.isEmpty { navTitles.append(label) }
            }
            if nowInTabBar && type == .button && snap.isSelected {
                selectedTab = label.isEmpty ? ident : label
            }
            if !ident.isEmpty && (ident.hasSuffix("-screen") || ident.hasSuffix("-sheet") ||
                ident == "transaction-detail" || ident == "vault-intro" || ident == "vault-search") {
                screenIdentifiers.append(ident)
            }

            // Heuristic for horizontal vs vertical scroll views: inspect children bounding box
            var childHorizontalScroll = inHorizontalScroll
            var childVerticalScroll = inVerticalScroll
            if type == .scrollView || type == .collectionView || type == .table {
                let children = snap.children
                var maxChildWidth: CGFloat = 0
                var maxChildRight: CGFloat = frame.minX
                var minChildLeft: CGFloat = frame.maxX
                for c in children {
                    maxChildWidth = max(maxChildWidth, c.frame.width)
                    maxChildRight = max(maxChildRight, c.frame.maxX)
                    minChildLeft = min(minChildLeft, c.frame.minX)
                }
                let spansHorizontally = (maxChildRight > frame.maxX + 8) || (minChildLeft < frame.minX - 8)
                if spansHorizontally && frame.height < viewport.height * 0.65 {
                    childHorizontalScroll = true
                } else {
                    childVerticalScroll = true
                }
            }

            let isInteractive = interactiveTypes.contains(type)
            let isText = textTypes.contains(type)

            let node = BombadilNode(
                id: id,
                parentId: parentId,
                depth: depth,
                elementTypeRaw: type.rawValue,
                elementTypeName: Self.typeName(type),
                identifier: ident,
                label: label,
                value: valueStr,
                title: title,
                x: Double(frame.origin.x),
                y: Double(frame.origin.y),
                width: Double(frame.size.width),
                height: Double(frame.size.height),
                isEnabled: snap.isEnabled,
                isSelected: snap.isSelected,
                inHorizontalScrollView: inHorizontalScroll,
                inVerticalScrollView: inVerticalScroll,
                inKeyboard: nowInKeyboard,
                inTabBar: nowInTabBar,
                inNavigationBar: nowInNavBar,
                inSheet: nowInSheet,
                inSegmentedControl: nowInSegmented,
                isInteractive: isInteractive,
                isText: isText
            )
            nodes.append(node)

            for child in snap.children {
                walk(
                    child,
                    parentId: id,
                    depth: depth + 1,
                    inHorizontalScroll: childHorizontalScroll,
                    inVerticalScroll: childVerticalScroll,
                    inKeyboard: nowInKeyboard,
                    inTabBar: nowInTabBar,
                    inNavBar: nowInNavBar,
                    inSheet: nowInSheet,
                    inSegmented: nowInSegmented
                )
            }
        }

        walk(
            rootSnapshot,
            parentId: nil,
            depth: 0,
            inHorizontalScroll: false,
            inVerticalScroll: false,
            inKeyboard: false,
            inTabBar: false,
            inNavBar: false,
            inSheet: false,
            inSegmented: false
        )

        let navTitle = navTitles.last(where: { !$0.isEmpty })
        let topInteractiveIds = nodes
            .filter { $0.isInteractive && !$0.inKeyboard && !$0.inTabBar && $0.frame.intersects(viewport) }
            .prefix(8)
            .map { $0.identifier.isEmpty ? String($0.displayText.prefix(20)) : $0.identifier }
            .joined(separator: ",")
        let screenTag = screenIdentifiers.last ?? navTitle ?? selectedTab ?? "root"
        let signature = "\(screenTag)|tab:\(selectedTab ?? "-")|nav:\(navTitle ?? "-")|sheet:\(hasSheetOrModal ? 1 : 0)|kb:\(hasKeyboard ? 1 : 0)|ctl:\(topInteractiveIds)"

        return BombadilViewportSnapshot(
            timestamp: Date(),
            appState: state,
            viewport: viewport,
            nodes: nodes,
            screenSignature: signature,
            navTitle: navTitle,
            selectedTab: selectedTab,
            hasKeyboard: hasKeyboard,
            hasSheetOrModal: hasSheetOrModal,
            hasAlert: hasAlert,
            extractionMs: (CFAbsoluteTimeGetCurrent() - start) * 1000
        )
    }

    static func typeName(_ type: XCUIElement.ElementType) -> String {
        switch type {
        case .application: return "Application"
        case .window: return "Window"
        case .sheet: return "Sheet"
        case .alert: return "Alert"
        case .button: return "Button"
        case .staticText: return "StaticText"
        case .textField: return "TextField"
        case .secureTextField: return "SecureTextField"
        case .searchField: return "SearchField"
        case .textView: return "TextView"
        case .switch: return "Switch"
        case .link: return "Link"
        case .image: return "Image"
        case .scrollView: return "ScrollView"
        case .table: return "Table"
        case .collectionView: return "CollectionView"
        case .cell: return "Cell"
        case .navigationBar: return "NavigationBar"
        case .tabBar: return "TabBar"
        case .toolbar: return "Toolbar"
        case .keyboard: return "Keyboard"
        case .key: return "Key"
        case .segmentedControl: return "SegmentedControl"
        case .popover: return "Popover"
        case .menuButton: return "MenuButton"
        case .popUpButton: return "PopUpButton"
        case .other: return "Other"
        default: return "Type(\(type.rawValue))"
        }
    }
}
