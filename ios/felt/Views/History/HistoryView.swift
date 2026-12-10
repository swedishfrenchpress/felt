import SwiftUI

/// Every transaction, newest first. Pushed from "View all" on the wallet tab.
struct HistoryView: View {
    @EnvironmentObject var walletManager: WalletManager
    @ObservedObject var settings = SettingsManager.shared
    @ObservedObject private var shrincs = ShrincsVaultController.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    enum FilterMode: String, CaseIterable, Identifiable {
        case all
        case pending
        case completed
        var id: String { rawValue }
        var label: String {
            switch self {
            case .all:       return "All transactions"
            case .pending:   return "Pending only"
            case .completed: return "Completed only"
            }
        }
    }

    @State private var filter: FilterMode = .all
    @State private var searchText: String = ""
    /// System search is mounted only while active so the inactive drawer never
    /// sits under the large title. Mount with `isSearchPresented == true` so
    /// search takes over the top chrome; unmount as soon as it dismisses so
    /// we never flash the idle under-title bar (that flicker).
    @State private var isSearchMounted = false
    @State private var isSearchPresented = false
    @FocusState private var isSearchFocused: Bool
    @State private var selectedTransaction: WalletTransaction?

    private typealias HistoryItem = WalletTransaction

    /// The wallet's history has been read; until then the empty state waits.
    private var didInitialLoad: Bool { walletManager.hasLoadedTransactions }

    @State private var visibleCount: Int = 30
    @State private var scrollResetToken: UInt = 0
    @State private var hasBuiltCache = false
    @State private var cachedFiltered: [HistoryItem] = []
    @State private var cachedSections: [SectionWithOffset] = []
    @State private var cachedFirstId: String?
    @State private var timelineRevision: Int = 0
    @State private var lastTimelineIds: [String] = []
    private let pageStep: Int = 30
    private let prefetchLead: Int = 5

    private let rowHorizontalPadding: CGFloat = 4
    // Match MainWalletView's recent-list row metrics so spacing reads the
    // same from Home → History (16pt vertical padding, 4pt title/time gap).
    private let rowVerticalPadding: CGFloat = 16

    private var trimmedSearchText: String {
        searchText.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var activeSnapshot: (sections: [SectionWithOffset], totalCount: Int, firstId: String?) {
        if hasBuiltCache {
            return (cachedSections, cachedFiltered.count, cachedFirstId)
        }
        let initialFiltered = computeFiltered(allTransactions)
        let initialVisible = Array(initialFiltered.prefix(visibleCount))
        return (sectionsWithOffsets(for: initialVisible), initialFiltered.count, initialVisible.first?.id)
    }

    var body: some View {
        let snapshot = activeSnapshot
        Group {
                if snapshot.totalCount == 0 {
                    // Don't show the empty state until the wallet's history has
                    // been read, so it never swoops in for a beat before a
                    // populated list arrives. The pre-load branch must be a
                    // placeholder view, not nothing: an empty Group detaches
                    // every modifier below.
                    if didInitialLoad {
                        emptyStateView
                    } else {
                        Color.clear
                    }
                } else {
                    historyList(sections: snapshot.sections, totalCount: snapshot.totalCount, firstId: snapshot.firstId)
                }
        }
            .navigationTitle("History")
            // The tab bar stays where it is: History belongs to the wallet tab.
            .toolbar {
                // Search left of Filter — same trailing action order as Android.
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button {
                        toggleSearch()
                    } label: {
                        Image(systemName: "magnifyingglass")
                            .font(.body.weight(.medium))
                    }
                    .accessibilityLabel(isSearchPresented ? "Hide search" : "Search history")

                    Menu {
                        Picker("Filter", selection: $filter) {
                            ForEach(FilterMode.allCases) { mode in
                                Text(mode.label).tag(mode)
                            }
                        }
                    } label: {
                        Image(systemName: filter == .all
                              ? "line.3.horizontal.decrease"
                              : "line.3.horizontal.decrease.circle.fill")
                            .font(.body.weight(.medium))
                    }
                    .accessibilityLabel("Filter transactions")
                    .accessibilityValue(filter.label)
                }
                .withoutSharedBackground()
            }
            // Mount `.searchable` only while searching (see `isSearchMounted`).
            .modifier(HistorySearchMount(
                isMounted: isSearchMounted,
                text: $searchText,
                isPresented: $isSearchPresented,
                isFocused: $isSearchFocused
            ))
            .onChange(of: filter) { _, _ in
                visibleCount = pageStep
                rebuildFiltered()
                scrollResetToken &+= 1
                HapticFeedback.selection()
            }
            .onChange(of: searchText) { _, _ in
                visibleCount = pageStep
                rebuildFiltered()
            }
            .onChange(of: visibleCount) { _, _ in
                rebuildVisibleSections()
            }
            .onChange(of: isSearchPresented) { _, presented in
                if presented {
                    isSearchFocused = true
                } else {
                    searchText = ""
                    visibleCount = pageStep
                    // Unmount immediately so we never land on the inactive
                    // drawer-under-title state (that flash is what made the
                    // large title flicker on dismiss).
                    isSearchMounted = false
                }
            }
            // Presented here, not on the wallet page: this pushed page is
            // what shows behind the sheet, so it owns the sheet and the blur.
            .backdropSheet(item: $selectedTransaction) { transaction in
                TransactionDetailView(transaction: transaction)
                    .environmentObject(walletManager)
            }
            .onAppear {
                rebuildFiltered(seedTimeline: !hasBuiltCache)
            }
            .task {
                // Opening History asks the server once, so a payment that just
                // confirmed shows without a pull.
                await walletManager.sync()
                await shrincs.attach(to: walletManager)
            }
            .onChange(of: walletManager.transactions) { _, _ in
                visibleCount = min(visibleCount, max(pageStep, allTransactions.count))
                rebuildFiltered()
            }
            .onChange(of: shrincs.transactions) { _, _ in
                visibleCount = min(visibleCount, max(pageStep, allTransactions.count))
                rebuildFiltered()
            }
        .bottomSheetBackdropHost()
        .accessibilityIdentifier("history-screen")
    }

    // MARK: - History List

    private func toggleSearch() {
        if isSearchPresented || isSearchMounted {
            isSearchFocused = false
            isSearchPresented = false
        } else {
            // Present before mount so searchable appears already active —
            // search takes over the top; no inactive bar under the title.
            isSearchPresented = true
            isSearchMounted = true
        }
    }

    private func historyList(
        sections: [SectionWithOffset],
        totalCount: Int,
        firstId: String?
    ) -> some View {
        ScrollViewReader { proxy in
            // A `List` (not a hand-built ScrollView) is what `.searchable` and
            // `.refreshable` are designed to coordinate with — it owns the
            // UISearchController/refresh-control plumbing so pull-to-refresh
            // stays stable while search is presented. Section headers stay as
            // plain rows (not `Section` headers) to keep them non-pinned, and
            // native separators are hidden so activity rows flow on the canvas.
            List {
                ForEach(sections, id: \.title) { entry in
                    sectionHeader(entry.title)
                        .listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16))
                        .listRowSeparator(.hidden)
                        .listRowBackground(Color.clear)

                    ForEach(entry.items) { indexed in
                        VStack(spacing: 0) {
                            transactionRow(transaction: indexed.transaction)
                        }
                        .id(indexed.id)
                        .onAppear {
                            if indexed.globalIndex >= visibleCount - prefetchLead {
                                extendWindow(totalCount: totalCount)
                            }
                        }
                        .listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16))
                        .listRowSeparator(.hidden)
                        .listRowBackground(Color.clear)
                    }
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .contentMargins(.bottom, 32, for: .scrollContent)
            // A payment landing while History shows plays the system list
            // insertion: rows below glide down, the new row fades in where it
            // sits. Keyed on the wallet's timeline only, so filter and search
            // changes keep their own behaviour; the first load stays still.
            // Reduce motion: rows change in place, nothing moves.
            .animation(
                didInitialLoad && !reduceMotion ? FeltMotion.arrival : nil,
                value: timelineRevision
            )
            // The wallet and the vault are asked at the same time: neither
            // answer waits on the other, and the vault looks again by itself
            // when the wallet's payments change.
            .refreshable {
                async let wallet: Void = walletManager.refresh()
                async let vault: Void = shrincs.refresh()
                _ = await (wallet, vault)
            }
            .onChange(of: scrollResetToken) { _, _ in
                if let firstId {
                    if reduceMotion {
                        proxy.scrollTo(firstId, anchor: .top)
                    } else {
                        withAnimation(FeltMotion.flip) {
                            proxy.scrollTo(firstId, anchor: .top)
                        }
                    }
                }
            }
        }
    }

    private func extendWindow(totalCount: Int) {
        guard visibleCount < totalCount else { return }
        visibleCount = min(visibleCount + pageStep, totalCount)
    }

    private func computeFiltered(_ txs: [HistoryItem]) -> [HistoryItem] {
        let filtered: [HistoryItem]
        switch filter {
        case .all:
            filtered = txs
        case .pending:
            filtered = txs.filter { $0.status == .pending }
        case .completed:
            filtered = txs.filter { $0.status == .completed }
        }
        let query = trimmedSearchText
        if query.isEmpty {
            return filtered
        }
        let vault = VaultManager.shared
        return filtered.filter { HistorySearch.matches(query: query, transaction: $0, vaultMove: vault.move(for: $0)) }
    }

    private func rebuildFiltered(seedTimeline: Bool = false) {
        let txs = allTransactions
        let ids = txs.map(\.id)
        if seedTimeline {
            lastTimelineIds = ids
        } else if ids != lastTimelineIds {
            lastTimelineIds = ids
            timelineRevision &+= 1
        }
        cachedFiltered = computeFiltered(txs)
        rebuildVisibleSections()
        hasBuiltCache = true
    }

    private func rebuildVisibleSections() {
        let visible = Array(cachedFiltered.prefix(visibleCount))
        cachedFirstId = visible.first?.id
        cachedSections = sectionsWithOffsets(for: visible)
    }

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .cashuText(.overline)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 4)
            .padding(.top, 16)
            .padding(.bottom, 8)
    }

    private struct IndexedItem: Identifiable {
        let globalIndex: Int
        let transaction: HistoryItem
        var id: String { transaction.id }
    }

    private struct SectionWithOffset {
        let title: String
        let items: [IndexedItem]
    }

    /// groupedSections paired with a running row offset, so each row carries
    /// its global index without per-body `Array(enumerated())` allocations.
    private func sectionsWithOffsets(for items: [HistoryItem]) -> [SectionWithOffset] {
        var result: [SectionWithOffset] = []
        var offset = 0
        for g in groupedSections(for: items) {
            var indexed: [IndexedItem] = []
            indexed.reserveCapacity(g.items.count)
            for item in g.items {
                indexed.append(IndexedItem(globalIndex: offset, transaction: item))
                offset += 1
            }
            result.append(SectionWithOffset(title: g.title, items: indexed))
        }
        return result
    }

    // MARK: - Grouping

    private struct HistoryGroup {
        let title: String
        let items: [HistoryItem]
    }

    private func groupedSections(for items: [HistoryItem]) -> [HistoryGroup] {
        guard !items.isEmpty else { return [] }

        let calendar = Calendar.current
        let now = Date()
        let startOfToday = calendar.startOfDay(for: now)
        let startOfYesterday = calendar.date(byAdding: .day, value: -1, to: startOfToday) ?? startOfToday
        let startOfThisWeek = calendar.dateInterval(of: .weekOfYear, for: now)?.start ?? startOfYesterday
        let startOfThisMonth = calendar.dateInterval(of: .month, for: now)?.start ?? startOfThisWeek

        var today: [HistoryItem] = []
        var yesterday: [HistoryItem] = []
        var thisWeek: [HistoryItem] = []
        var thisMonth: [HistoryItem] = []
        var earlier: [HistoryItem] = []

        for item in items {
            let d = item.date
            if d >= startOfToday {
                today.append(item)
            } else if d >= startOfYesterday {
                yesterday.append(item)
            } else if d >= startOfThisWeek {
                thisWeek.append(item)
            } else if d >= startOfThisMonth {
                thisMonth.append(item)
            } else {
                earlier.append(item)
            }
        }

        var groups: [HistoryGroup] = []
        if !today.isEmpty     { groups.append(.init(title: "Today",      items: today)) }
        if !yesterday.isEmpty { groups.append(.init(title: "Yesterday",  items: yesterday)) }
        if !thisWeek.isEmpty  { groups.append(.init(title: "This Week",  items: thisWeek)) }
        if !thisMonth.isEmpty { groups.append(.init(title: "This Month", items: thisMonth)) }
        if !earlier.isEmpty   { groups.append(.init(title: "Earlier",    items: earlier)) }
        return groups
    }

    // MARK: - Computed Properties

    /// On-chain Bitcoin transactions merged with live Liquid SHRINCS vault activity.
    private var allTransactions: [WalletTransaction] {
        var seen = Set<String>()
        var merged: [WalletTransaction] = []
        for tx in walletManager.transactions + shrincs.transactions where seen.insert(tx.id).inserted {
            merged.append(tx)
        }
        return merged.sorted { $0.date > $1.date }
    }

    // MARK: - Empty State

    @ViewBuilder
    private var emptyStateView: some View {
        if !trimmedSearchText.isEmpty {
            NativeEmptyState(
                title: "No Results",
                systemImage: "magnifyingglass",
                description: "No activity matches \"\(HistorySearch.echo(trimmedSearchText))\"."
            )
        } else if filter != .all {
            NativeEmptyState(
                title: "Nothing Here",
                systemImage: "line.3.horizontal.decrease.circle",
                description: "No transactions match this filter."
            )
        } else {
            NativeEmptyState(
                title: "No Activity Yet",
                systemImage: "clock.arrow.circlepath",
                description: "Your first payment will show up here."
            )
        }
    }

    // MARK: - Transaction Row

    private func transactionRow(transaction: WalletTransaction) -> some View {
        TransactionRowView(
            transaction: transaction,
            horizontalPadding: rowHorizontalPadding,
            verticalPadding: rowVerticalPadding
        ) {
            HapticFeedback.selection()
            isSearchFocused = false
            selectedTransaction = transaction
        }
    }
}

/// History search matching, extracted from HistoryView so it is unit-testable.
/// The title matches case-insensitively; the amount matches as a substring of
/// its raw value, and an address or transaction ID by any part of it. A vault
/// move also matches the vault's name, "Quantum vault".
enum HistorySearch {
    static func matches(query: String, transaction: WalletTransaction, vaultMove: VaultMove? = nil) -> Bool {
        let query = normalized(query)
        guard !query.isEmpty else { return true }
        if transaction.displayTitle(vaultMove: vaultMove).lowercased().contains(query) { return true }
        if vaultMove != nil, "quantum vault".contains(query) { return true }
        if "\(transaction.amount)".contains(query) { return true }
        if let address = transaction.address, address.lowercased().contains(query) { return true }
        if transaction.id.lowercased().contains(query) { return true }
        return false
    }

    /// The query as the empty state repeats it. A pasted address or
    /// transaction ID has nowhere to break, so the line wrapped it with
    /// hyphens it does not have; it is cut in the middle instead, as the
    /// app shows these everywhere.
    static func echo(_ query: String) -> String {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.contains(where: \.isWhitespace) else { return trimmed }
        return OpaqueString.middleTruncated(trimmed)
    }

    private static func normalized(_ query: String) -> String {
        query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }
}

/// Mounts system `.searchable` only while History search is active. Keeping it
/// permanently attached parks an inactive drawer under the large title; mounting
/// with `isPresented == true` already set lets search take over the top chrome
/// without that idle bar.
private struct HistorySearchMount: ViewModifier {
    let isMounted: Bool
    @Binding var text: String
    @Binding var isPresented: Bool
    var isFocused: FocusState<Bool>.Binding

    @ViewBuilder
    func body(content: Content) -> some View {
        if isMounted {
            content
                .searchable(text: $text, isPresented: $isPresented, prompt: "Search history")
                // What is searched for is mostly an address, a transaction ID
                // or an amount, which autocorrect and capitals only get wrong.
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
                .searchFocused(isFocused)
        } else {
            content
        }
    }
}

#Preview {
    HistoryView()
        .environmentObject(WalletManager())
}
