import SwiftUI

enum PaymentDetailMetrics {
    static let maxWidth: CGFloat = 320
    static let horizontalPadding: CGFloat = 16
    static let verticalPadding: CGFloat = 8
    static let minimumTouchHeight: CGFloat = 44
}

enum PaymentDetailLayout {
    case flow
    // Compact History sheets use their full width and roomier receipt rows.
    case history
}

extension View {
    /// Shared receipt typography and spacing; interactive rows keep native touch targets.
    func paymentDetailRow(layout: PaymentDetailLayout = .flow, isInteractive: Bool = false) -> some View {
        self
            .font(.footnote)
            .padding(.vertical, layout == .history ? 12 : PaymentDetailMetrics.verticalPadding)
            .frame(minHeight: isInteractive || layout == .history ? PaymentDetailMetrics.minimumTouchHeight : nil)
            .paymentDetailColumn(layout: layout)
    }

    /// The detail rows' column: their width and centring, with the text inset
    /// so it starts where a row's label does.
    func paymentDetailColumn(layout: PaymentDetailLayout = .flow) -> some View {
        self
            .padding(.horizontal, layout == .history ? 4 : PaymentDetailMetrics.horizontalPadding)
            .frame(maxWidth: layout == .history ? .infinity : PaymentDetailMetrics.maxWidth)
            .frame(maxWidth: .infinity)
    }
}

/// The notes that follow a screen's detail rows: a failed payment, a fee that
/// changed. Each is an `InlineNotice` in the rows' column and type,
/// its text lined up with the row labels, with no glyph, under one hairline.
/// A note under a field or an amount keeps the notice's own look.
///
/// Place it right after the rows, with the same outer inset as them. With no
/// notes it draws nothing, hairline included.
///
///     DetailNotes {
///         if let error { InlineNotice(message: error, severity: .error) }
///     }
struct DetailNotes<Content: View>: View {
    var layout: PaymentDetailLayout = .flow
    @ViewBuilder var content: Content

    /// Above the hairline: with the last row's own padding, the gap a row
    /// group leaves.
    static var ruleTopGap: CGFloat { 8 }

    /// Space above the note at `index`: under the hairline, then between notes.
    static func gap(beforeNoteAt index: Int) -> CGFloat {
        index == 0 ? 10 : 12
    }

    var body: some View {
        Group(subviews: content) { notes in
            if !notes.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    Rectangle()
                        .fill(Color(.separator))
                        .frame(height: 0.5)
                        .accessibilityHidden(true)
                    ForEach(Array(notes.enumerated()), id: \.element.id) { index, note in
                        note.padding(.top, Self.gap(beforeNoteAt: index))
                    }
                }
                .paymentDetailColumn(layout: layout)
                .padding(.top, Self.ruleTopGap)
                .transition(.opacity)
            }
        }
        .environment(\.noticeFollowsDetailRows, true)
    }
}

/// Preserve the compact two-column receipt at ordinary sizes; never truncate
/// payment facts to keep that shape when text or the value needs more space.
struct PaymentDetailPair<Value: View>: View {
    let label: String
    @ViewBuilder var value: () -> Value
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        if dynamicTypeSize.isAccessibilitySize {
            stacked
        } else {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    Text(label).foregroundStyle(.secondary)
                    Spacer(minLength: 16)
                    HStack(alignment: .firstTextBaseline) { value() }
                        .multilineTextAlignment(.trailing)
                        .fixedSize(horizontal: true, vertical: false)
                }
                stacked
            }
        }
    }

    private var stacked: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).foregroundStyle(.secondary)
            HStack(alignment: .firstTextBaseline) { value() }
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// One plain label and value on a confirm screen: a fee, a total, a memo.
struct PaymentDetailTextRow: View {
    let label: String
    let value: String
    /// The value is being worked out again. The last one keeps its width,
    /// unseen, under the status screen's mini spinner, so the row holds still
    /// and the new value replaces it in place.
    var isPending = false

    var body: some View {
        PaymentDetailPair(label: label) {
            Text(value)
                .fontWeight(.regular)
                .truncationMode(.tail)
                .opacity(isPending ? 0 : 1)
                .accessibilityHidden(isPending)
                .overlay(alignment: .trailing) {
                    if isPending {
                        ProgressView().controlSize(.mini)
                    }
                }
        }
        .paymentDetailRow()
        .accessibilityElement(children: .combine)
    }
}

/// A label and value row; with an action it becomes a button with a trailing glyph.
struct PaymentMetadataRow: View {
    let label: String
    let value: String
    var layout: PaymentDetailLayout = .flow
    /// The trailing glyph of a row that does something; nil for none.
    var symbol: String? = "pencil"
    var hint: String? = nil
    var action: (() -> Void)? = nil

    var body: some View {
        if let action {
            Button(action: action) { row }
                .buttonStyle(.plain)
                .accessibilityLabel(label)
                .accessibilityValue(value)
                .accessibilityHint(hint ?? "Edits the \(label.lowercased())")
        } else {
            row
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(label)
                .accessibilityValue(value)
        }
    }

    private var row: some View {
        PaymentDetailPair(label: label) {
            Text(value).fontWeight(.regular).truncationMode(.middle)
                .textSelection(.enabled)
            if action != nil, let symbol {
                Image(systemName: symbol)
                    .font(.footnote).foregroundStyle(.tertiary).padding(.leading, 4)
            }
        }
        .paymentDetailRow(layout: layout, isInteractive: action != nil)
        .contentShape(Rectangle())
    }
}

struct PaymentExplorerLink: View {
    let label: String
    let url: URL
    var layout: PaymentDetailLayout = .flow

    var body: some View {
        Link(destination: url) {
            HStack {
                Text(label).foregroundStyle(.secondary)
                Spacer(minLength: 16)
                Image(systemName: "arrow.up.right")
                    .font(.caption.weight(.semibold)).foregroundStyle(.tertiary)
            }
            .paymentDetailRow(layout: layout, isInteractive: true)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .simultaneousGesture(TapGesture().onEnded { HapticFeedback.selection() })
        .accessibilityHint("Opens the block explorer in your browser")
    }
}

/// Native presentation for a transaction's receipt: a titled sheet that hugs
/// its content.
struct ActivityDetailSheet<Content: View>: View {
    let title: String
    var contentHeight: CGFloat = 0
    var fitsContent = false
    @ViewBuilder var content: () -> Content
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            content()
                .navigationBarTitleDisplayMode(.inline)
                .toolbarBackground(.hidden, for: .navigationBar)
                .toolbar {
                    ToolbarItem(placement: .principal) {
                        // A receipt that turns into its vault trip's other
                        // half cross-fades its title with the rest.
                        Text(title).font(.headline)
                            .contentTransition(.opacity)
                    }
                    .withoutSharedBackground()
                }
        }
        .walletSheetSurface(fillsScreen: !fitsContent)
        .contentFitDetent(contentHeight, enabled: fitsContent, estimate: 500, navigationBar: true)
        .presentationDragIndicator(.visible)
        .accessibilityAction(.escape) { dismiss() }
    }
}
