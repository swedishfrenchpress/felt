import XCTest

/// One element of the screen, flattened from the accessibility tree.
struct ExplorerNode {
    let index: Int
    let parent: Int?
    let type: XCUIElement.ElementType
    let identifier: String
    let label: String
    let value: String
    let frame: CGRect
    let isEnabled: Bool
    let isSelected: Bool
    /// Inside the keyboard: never judged, never tapped.
    let inKeyboard: Bool
    /// Inside a navigation bar, which the system lays out.
    let inNavigationBar: Bool
    /// Inside the app's tab bar: leaves the vault, so the walk never taps it.
    let inTabBar: Bool
    /// The catalogue's own data picker along the bottom. Not part of any
    /// design under test: left out of every check, and tapped only as a
    /// deliberate fresh start.
    let inDataPicker: Bool

    /// Everything the node says, for the copy and leaf checks.
    var words: String { value.isEmpty || value == label ? label : "\(label) \(value)" }

    var isControl: Bool {
        switch type {
        case .button, .link, .switch, .toggle, .textField, .secureTextField, .slider, .stepper: true
        default: false
        }
    }

    var isText: Bool { type == .staticText || type == .textView }

    var summary: String {
        let name = identifier.isEmpty ? String(label.prefix(28)) : identifier
        return "\(type.explorerName):\(name)"
    }
}

/// The whole screen at one moment, read in one round trip.
struct ExplorerSnapshot {
    let nodes: [ExplorerNode]
    let viewport: CGRect
    let isForeground: Bool
    let takenAt: Date

    static let notForeground = ExplorerSnapshot(nodes: [], viewport: .zero, isForeground: false, takenAt: Date())

    static func capture(_ app: XCUIApplication) -> ExplorerSnapshot {
        guard app.state == .runningForeground else { return .notForeground }
        guard let root = try? app.snapshot() else {
            return ExplorerSnapshot(nodes: [], viewport: .zero, isForeground: true, takenAt: Date())
        }
        var nodes: [ExplorerNode] = []
        func walk(_ element: XCUIElementSnapshot, parent: Int?, keyboard: Bool, navigation: Bool, tabs: Bool, picker: Bool) {
            let keyboard = keyboard || element.elementType == .keyboard
            let tabs = tabs || element.elementType == .tabBar
            let navigation = navigation || element.elementType == .navigationBar
            let picker = picker || element.identifier == "catalog-data-picker"
            let index = nodes.count
            nodes.append(ExplorerNode(
                index: index,
                parent: parent,
                type: element.elementType,
                identifier: element.identifier,
                label: element.label,
                value: (element.value as? String) ?? "",
                frame: element.frame,
                isEnabled: element.isEnabled,
                isSelected: element.isSelected,
                inKeyboard: keyboard,
                inNavigationBar: navigation,
                inTabBar: tabs,
                inDataPicker: picker
            ))
            for child in element.children {
                walk(child, parent: index, keyboard: keyboard, navigation: navigation, tabs: tabs, picker: picker)
            }
        }
        walk(root, parent: nil, keyboard: false, navigation: false, tabs: false, picker: false)
        let window = nodes.first { $0.type == .window }?.frame ?? root.frame
        return ExplorerSnapshot(nodes: nodes, viewport: window, isForeground: true, takenAt: Date())
    }

    // MARK: - Reading it

    /// The nodes a person can see: on screen, with a size, outside the
    /// keyboard and the catalogue's picker.
    var visible: [ExplorerNode] {
        nodes.filter { node in
            !node.inKeyboard && !node.inDataPicker && node.frame.width > 0.5 && node.frame.height > 0.5
                && node.frame.intersects(viewport)
        }
    }

    func node(_ identifier: String) -> ExplorerNode? {
        nodes.first { $0.identifier == identifier && !$0.inDataPicker }
    }

    func has(_ identifier: String) -> Bool { node(identifier) != nil }

    /// The heading under the vault's picture: Protected, Signing, Found it,
    /// Matched key, Sending, Confirmed (or Moving in).
    var stage: String? {
        guard let words = node("shrincs-stage")?.label else { return nil }
        return ExplorerProperties.stageNames.first { words.hasPrefix($0) }
    }

    /// The picture itself: one element, read as a sentence that starts with
    /// what it is.
    var picture: ExplorerNode? {
        nodes.first { $0.label.hasPrefix("SHRINCS key tree") }
    }

    /// The stateful leaf the picture draws as the live one, read from its sentence.
    var pictureLeaf: Int? {
        guard let words = picture?.label, let range = words.range(of: #"leaf (\d+) of"#, options: .regularExpression) else { return nil }
        return Int(words[range].dropFirst(5).prefix { $0.isNumber })
    }

    var navigationTitle: String? {
        nodes.first { $0.type == .navigationBar }.map { $0.identifier.isEmpty ? $0.label : $0.identifier }
    }

    var hasSheet: Bool { has("shrincs-copy-direct-address") }

    /// Names the screen: where the vault stands, whether a sheet is up, and
    /// the first few controls. Leaves out what changes on its own (amounts,
    /// times), or every step would look new.
    var signature: String {
        guard isForeground else { return "NOT_FOREGROUND" }
        guard !nodes.isEmpty else { return "SNAPSHOT_ERROR" }
        let screen = has("shrincs-vault-screen") ? "shrincs" : (navigationTitle ?? "unknown")
        let controls = visible.filter { $0.isControl && !$0.inNavigationBar }
            .prefix(8)
            .map { $0.identifier.isEmpty ? String($0.label.prefix(16)) : $0.identifier }
        return [
            screen,
            "stage:\(stage ?? "-")",
            "sheet:\(hasSheet ? 1 : 0)",
            "ctl:\(controls.joined(separator: ","))",
        ].joined(separator: "|")
    }

    func isAncestor(_ a: ExplorerNode, of b: ExplorerNode) -> Bool {
        var parent = b.parent
        while let index = parent {
            if index == a.index { return true }
            parent = nodes[index].parent
        }
        return false
    }
}

extension XCUIElement.ElementType {
    var explorerName: String {
        switch self {
        case .button: "button"
        case .link: "link"
        case .staticText: "text"
        case .image: "image"
        case .other: "other"
        case .switch, .toggle: "switch"
        case .navigationBar: "navbar"
        case .scrollView: "scroll"
        case .segmentedControl: "segmented"
        default: "type\(rawValue)"
        }
    }
}
