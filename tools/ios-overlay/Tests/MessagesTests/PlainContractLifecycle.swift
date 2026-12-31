// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
@testable import MessagesCore
import Synchronization
import Testing

/// In this test target only, the pinned tests say `AccountLifecycle` and get this one. It hands everything on to the pinned planner and
/// notes what they asked of it and what it said. So their cases are recorded as they are, and their own #expect lines judge them.
enum AccountLifecycle {
    private typealias Pinned = MessagesCore.AccountLifecycle
    typealias DeletionScope = MessagesCore.AccountLifecycle.DeletionScope
    typealias EndReason = MessagesCore.AccountLifecycle.EndReason
    typealias EraseExpectation = MessagesCore.AccountLifecycle.EraseExpectation
    typealias Event = MessagesCore.AccountLifecycle.Event
    typealias Fact = MessagesCore.AccountLifecycle.Fact
    typealias LocalFiles = MessagesCore.AccountLifecycle.LocalFiles
    typealias PendingDelete = MessagesCore.AccountLifecycle.PendingDelete
    typealias PlannedStep = MessagesCore.AccountLifecycle.PlannedStep
    typealias SignOutConfirmation = MessagesCore.AccountLifecycle.SignOutConfirmation
    typealias SignOutTicket = MessagesCore.AccountLifecycle.SignOutTicket
    typealias StaleError = MessagesCore.AccountLifecycle.StaleError
    typealias State = MessagesCore.AccountLifecycle.State
    typealias StatusContext = MessagesCore.AccountLifecycle.StatusContext
    typealias StatusReply = MessagesCore.AccountLifecycle.StatusReply
    typealias StatusWord = MessagesCore.AccountLifecycle.StatusWord
    typealias Step = MessagesCore.AccountLifecycle.Step

    enum Call: Equatable {
        case plan(Event, [PlannedStep]), owed([PlannedStep]), pendingFolderErase(Bool), ownerless(Bool), locallyErased(ID16, PendingDelete, Bool)
    }

    /// What one pinned test asked, in its order.
    final class Notes: Sendable {
        let all = Mutex<[(State, Call)]>([])
        func add(_ state: State, _ call: Call) { all.withLock { if !$0.contains(where: { $0.0 == state && $0.1 == call }) { $0.append((state, call)) } } }
    }

    @TaskLocal static var notes: Notes?

    static func plan(_ state: State, _ event: Event) -> [PlannedStep] {
        let out = Pinned.plan(state, event)
        notes?.add(state, .plan(event, out))
        return out
    }
    static func owed(_ state: State) -> [PlannedStep] {
        let out = Pinned.owed(state)
        notes?.add(state, .owed(out))
        return out
    }
    static func hasPendingFolderErase(in state: State) -> Bool {
        let out = Pinned.hasPendingFolderErase(in: state)
        notes?.add(state, .pendingFolderErase(out))
        return out
    }
    static func hasOwnerlessLocalFiles(in state: State) -> Bool {
        let out = Pinned.hasOwnerlessLocalFiles(in: state)
        notes?.add(state, .ownerless(out))
        return out
    }
    static func isLocallyErased(for account: ID16, record: PendingDelete, in state: State) -> Bool {
        let out = Pinned.isLocallyErased(for: account, record: record, in: state)
        notes?.add(state, .locallyErased(account, record, out))
        return out
    }

    static func tokenID(of raw: Data) -> ID16? { Pinned.tokenID(of: raw) }
    static func vaultEntries(from names: [ResetProofName]) -> [ID16: ResetProofVault.Entry] { Pinned.vaultEntries(from: names) }
    static func resolveStatusWord(from reply: StatusReply, isActiveCheck: Bool) -> StatusWord { Pinned.resolveStatusWord(from: reply, isActiveCheck: isActiveCheck) }
    static func splitAtNetwork(_ steps: [PlannedStep]) -> (local: [PlannedStep], rest: [PlannedStep]) { Pinned.splitAtNetwork(steps) }
    static func run(_ event: Event, on executor: some AccountLifecycleExecutor) async throws { try await Pinned.run(event, on: executor) }
    static func executeLocalPrefix(state: State, event: Event, perform: (Step) throws -> Void, onContinueError: (Step, any Error) -> Void = { _, _ in }) throws -> [PlannedStep] {
        try Pinned.executeLocalPrefix(state: state, event: event, perform: perform, onContinueError: onContinueError)
    }
    @discardableResult static func runAnsweredSync(
        id: ID16, word: StatusWord, state: State, noteLiveToken: (ID16) -> Void, clearLiveToken: (ID16) -> Void, perform: (Step) throws -> Void, onContinueError: (Step, any Error) -> Void
    ) -> Bool {
        Pinned.runAnsweredSync(id: id, word: word, state: state, noteLiveToken: noteLiveToken, clearLiveToken: clearLiveToken, perform: perform, onContinueError: onContinueError)
    }
    static func runSignOutConfirmedSync(
        id: ID16, word: ResetProofVault.Word?, state: State, clearLiveToken: (ID16) -> Void, cancelSignOutInFlight: (ID16) -> Void, perform: (Step) throws -> Void, onContinueError: (Step, any Error) -> Void
    ) {
        Pinned.runSignOutConfirmedSync(id: id, word: word, state: state, clearLiveToken: clearLiveToken, cancelSignOutInFlight: cancelSignOutInFlight, perform: perform, onContinueError: onContinueError)
    }
}

/// The names and the words of the file.
private enum Say {
    typealias L = AccountLifecycle
    typealias T = AccountLifecyclePlanTests
    static let known: [(String, ID16)] = [("a", T.a), ("b", T.b), ("t1", T.t1), ("t2", T.t2), ("t3", T.t3), ("t4", T.t4), ("unknown", ResetProofVault.unknownAccount)]

    /// An id of the pinned tests is one byte sixteen times.
    static func id(_ id: ID16) -> String {
        if let name = known.first(where: { $0.1 == id })?.0 { return name }
        let bytes = Array(id.bytes)
        precondition(Set(bytes).count == 1, "an id that is not the same on every run")
        return "x" + String(format: "%02x", bytes[0])
    }
    static func id(_ id: ID16?) -> String { id.map { Self.id($0) } ?? "none" }
    static func fact(_ f: L.Fact) -> String {
        switch f {
        case .sessionFile: "session file"; case .sessionItem: "session item"; case .check: "check"; case .vault: "vault"
        case .pendingItems: "pending items"; case .pendingList: "pending list"; case .pendingDeletes: "pending deletes"; case .pendingFolderErase: "pending folder erase"
        }
    }
    static func scope(_ s: L.DeletionScope) -> String { s == .wholeVault ? "whole vault" : "account only" }
    static func record(_ r: L.PendingDelete) -> String { scope(r.scope) + (r.localErased ? ", files erased" : "") + (r.secretsDeleted ? ", secrets deleted" : "") }
    static func word(_ w: ResetProofVault.Word) -> String {
        switch w { case .proof(let account, let at): "proof \(id(account)) \(at)"; case .cannotSay: "cannot say"; case .no: "no" }
    }
    static func reason(_ r: L.EndReason?) -> ContractValue { ContractValue(r?.rawValue) }
    static func word(_ w: L.StatusWord) -> [(String, ContractValue)] {
        switch w {
        case .live: [("word", "live")]
        case .accountDeleted: [("word", "account deleted")]
        case .expired: [("word", "expired")]
        case .ended(let verdict, let why): [("word", "ended"), ("verdict", .string(word(verdict))), ("reason", reason(why))]
        }
    }

    /// A member is there only when it is not what an empty state has.
    static func state(_ s: L.State) -> ContractValue {
        var out: [(String, ContractValue)] = [("epoch", ContractValue(s.sessionEpoch)), ("vault_generation", ContractValue(s.vaultGeneration))]
        func list(_ name: String, _ items: [String]) { if !items.isEmpty { out.append((name, ContractValue(items))) } }
        if let x = s.session {
            out.append(("session", ["account": .string(id(x.account)), "token": ContractValue(x.tokenID.map { id($0) }), "invalid": .bool(x.invalid), "names_the_item": .bool(x.fileNamesSessionItem)]))
        }
        if let x = s.sessionItemTokenID { out.append(("session_item", .string(id(x)))) }
        if let x = s.checkTokenID { out.append(("check", .string(id(x)))) }
        list("vault", s.vault.sorted { $0.key < $1.key }.map { "\(id($0.key)): \($0.value.kind == .proof ? "proof" : "to ask") \(id($0.value.account))" })
        list("pending_list", s.pendingList.map { id($0) })
        list("pending_items", s.pendingItems.sorted().map { id($0) })
        list("live", s.liveTokens.sorted().map { id($0) })
        list("pending_deletes", s.pendingDeletes.sorted { $0.key < $1.key }.map { "\(id($0.key)): \(record($0.value))" })
        if s.pendingFolderErase { out.append(("pending_folder_erase", true)) }
        let f = s.localFiles
        list("files", (f.sessionFilePresent ? ["session"] : []) + (f.sessionFileAccount.map { ["session of \(id($0))"] } ?? []) + (f.storeFilesPresent ? ["store"] : []) + (f.profilePhotoPresent ? ["photo"] : [])
            + (f.storeFilesUnreadable ? ["store unreadable"] : []) + (f.profilePhotoUnreadable ? ["photo unreadable"] : []))
        list("unreadable", L.Fact.allCases.filter(s.unreadable.contains).map(fact))
        return .object(out)
    }

    static func event(_ e: L.Event) -> ContractValue {
        switch e {
        case .signIn(let a, let t): ["do": "sign in", "account": .string(id(a)), "token": .string(id(t))]
        case .signOut: ["do": "sign out"]
        case .confirmSwitch(let a, let t): ["do": "confirm switch", "account": .string(id(a)), "token": .string(id(t))]
        case .deleteAccount(let a, let g): ["do": "delete account", "account": .string(id(a)), "asked_epoch": ContractValue(g)]
        case .endLocal: ["do": "end local"]
        case .sessionEnded(let t, let w, let saved): ["do": "session ended", "token": .string(id(t)), "verdict": .string(word(w)), "saved": .bool(saved)]
        case .startFresh: ["do": "start fresh"]
        case .start: ["do": "start"]
        case .retryPending: ["do": "retry pending"]
        case .answered(let t, let w): .object([("do", "answered"), ("token", .string(id(t)))] + word(w))
        case .signOutConfirmed(let t, let w): ["do": "sign out confirmed", "token": .string(id(t)), "verdict": ContractValue(w.map { word($0) })]
        }
    }

    static func expectation(_ e: L.EraseExpectation) -> String { "account \(id(e.account)), item \(id(e.sessionItemTokenID)), file \(id(e.sessionFileTokenID)), epoch \(e.sessionEpoch)" }

    static func step(_ s: L.Step) -> String {
        switch s {
        case .fail(.unreadableState): "fail: unreadable state"
        case .sweep(let ending): ending ? "sweep, ending" : "sweep"
        case .ensureHeld(let t): "ensure held \(id(t))"
        case .deleteInvalidSession(let t, let epoch, let held, let check): "delete invalid session \(id(t)), epoch \(epoch)\(held ? ", must be held" : "")\(check ? ", must be the check" : "")"
        case .scopePendingDeletes: "scope pending deletes"
        case .recordPendingDelete(let a, let s, let erased, let epoch): "record pending delete \(id(a)), \(scope(s))\(erased ? ", files erased" : ""), epoch \(epoch.map(String.init) ?? "any")"
        case .confirmLocalErased(let a): "confirm local erased \(id(a))"
        case .checkJoinedKeyNotes(let a): "check joined key notes \(id(a))"
        case .revokeJoinedKey(let a, let t): "revoke joined key \(id(a)), token \(id(t))"
        case .writeSession(let a, let t, let epoch): "write session \(id(a)) \(id(t)), epoch \(epoch)"
        case .keepCheck(let t, let epoch): "keep check \(id(t)), epoch \(epoch)"
        case .releaseCheck(let t, let epoch): "release check \(id(t)), epoch \(epoch)"
        case .dropCheck(let t, let epoch): "drop check \(id(t)), epoch \(epoch)"
        case .forget(let a, let epoch): "forget all but \(id(a)), epoch \(epoch)"
        case .keepPending(let t): "keep pending \(id(t))"
        case .listOrphan(let t): "list orphan \(id(t))"
        case .askStatus(let all): "ask status \(all.map { id($0) }.joined(separator: " "))"
        case .recordAnswer(let t, let w, let generation): "record answer \(id(t)), \(word(w)), generation \(generation)"
        case .signOutOnServer(let t): "sign out on server \(id(t))"
        case .dropPending(let t): "drop pending \(id(t))"
        case .revalidateErase(let e): "revalidate erase, \(expectation(e))"
        case .erase(let key, let e, let item, let deletes): "erase\(key ? " with the account key" : ""), \(expectation(e))\(item ? "" : ", item not checked")\(deletes.isEmpty ? "" : ", for the deletes of \(deletes.map { id($0) }.joined(separator: " "))")"
        case .deleteEverything(let a, let s): "delete everything \(id(a)), \(scope(s))"
        case .readStartFreshTokens(let a): "read start fresh tokens \(id(a))"
        }
    }
    static func steps(_ all: [L.PlannedStep]) -> ContractValue { ContractValue(all.map { "\(step($0.step)) | \($0.policy == .abort ? "abort" : "go on")" }) }

    static func call(_ c: L.Call) -> ContractValue {
        switch c {
        case .plan(let e, let out): ["ask": "plan", "event": event(e), "steps": steps(out)]
        case .owed(let out): ["ask": "owed", "steps": steps(out)]
        case .pendingFolderErase(let is_): ["ask": "has pending folder erase", "is": .bool(is_)]
        case .ownerless(let is_): ["ask": "has ownerless files", "is": .bool(is_)]
        case .locallyErased(let a, let r, let is_): ["ask": "is locally erased", "account": .string(id(a)), "record": .string(record(r)), "is": .bool(is_)]
        }
    }
}

/// SplitMix64: the walks are the same in every run.
private struct Dice {
    var state: UInt64
    mutating func next(_ n: Int) -> Int {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return Int((z ^ (z >> 31)) % UInt64(n))
    }
    mutating func one(in n: Int) -> Bool { next(n) == 0 }
    mutating func of<T>(_ all: [T]) -> T { all[next(all.count)] }
}

/// A phone that does nothing but note what the shared runner asks of it. A step that is named in `fails` throws each time. The state is the
/// same for every question of a run: what follows from a change of state is in the plans.
private actor ScriptedPhone: AccountLifecycleExecutor {
    typealias L = AccountLifecycle
    struct Refused: Error {}
    let state: L.State, fails: Set<String>, replies: [ID16: L.StatusReply], confirmed: [ID16: ResetProofVault.Word]
    let log = Mutex<[String]>([])

    init(_ state: L.State, fails: Set<String>, replies: [ID16: L.StatusReply], confirmed: [ID16: ResetProofVault.Word]) {
        self.state = state
        self.fails = fails
        self.replies = replies
        self.confirmed = confirmed
    }

    nonisolated func note(_ line: String) { log.withLock { $0.append(line) } }
    private func perform(_ step: L.Step) throws {
        let name = Say.step(step)
        note("do \(name)")
        if fails.contains(name) { throw Refused() }
    }

    func runLocalPrefix(for event: L.Event) throws -> [L.PlannedStep] {
        note("begin")
        return try L.executeLocalPrefix(state: state, event: event, perform: perform) { step, _ in note("owes \(Say.step(step))") }
    }
    func runLocalSteps(_ steps: [L.PlannedStep]) throws {
        note("local again")
        try MessagesCore.AccountLifecycle.executeSync(steps, perform: perform) { step, _ in note("owes \(Say.step(step))") }
    }
    func beginStatusCheck(ids: [ID16]) -> L.StatusContext {
        note("begin status check \(ids.map { Say.id($0) }.joined(separator: " "))")
        return .init(generation: state.vaultGeneration, epoch: state.sessionEpoch)
    }
    func fetchStatus(of id: ID16, context: L.StatusContext) -> L.StatusReply? {
        note("fetch status \(Say.id(id))")
        return replies[id]
    }
    func finishStatusCheck(id: ID16, reply: L.StatusReply, context: L.StatusContext) -> Bool {
        let word = L.resolveStatusWord(from: reply, isActiveCheck: state.session?.invalid == true && state.checkTokenID == id)
        note("finish status check \(Say.id(id))")
        return L.runAnsweredSync(
            id: id, word: word, state: state, noteLiveToken: { note("live \(Say.id($0))") }, clearLiveToken: { note("not live \(Say.id($0))") }, perform: perform,
            onContinueError: { step, _ in note("owes \(Say.step(step))") }
        )
    }
    func prepareSignOutOnServer(_ id: ID16) throws -> L.SignOutTicket? {
        note("prepare sign out \(Say.id(id))")
        if fails.contains("prepare sign out \(Say.id(id))") { throw Refused() }
        return fails.contains("no ticket \(Say.id(id))") ? nil : .init(id: id, generation: state.vaultGeneration)
    }
    func performSignOutOnServer(_ ticket: L.SignOutTicket) -> L.SignOutConfirmation? {
        note("sign out on server \(Say.id(ticket.id))")
        return confirmed[ticket.id].map { .init(word: $0) }
    }
    func finishSignOutOnServer(ticket: L.SignOutTicket, confirmation: L.SignOutConfirmation?) {
        note("finish sign out \(Say.id(ticket.id))")
        guard let confirmation else { return }
        L.runSignOutConfirmedSync(
            id: ticket.id, word: confirmation.word, state: state, clearLiveToken: { note("not live \(Say.id($0))") }, cancelSignOutInFlight: { note("sign out no longer under way \(Say.id($0))") },
            perform: perform, onContinueError: { step, _ in note("owes \(Say.step(step))") }
        )
    }
    nonisolated func logContinueError(_ step: L.Step, _ error: any Error) { note("owes \(Say.step(step))") }
    func lines() -> [String] { log.withLock { $0 } }
}

/// `messages/lifecycle/account-lifecycle.json`: signing in and out, a switch, Delete Account, an ended session and the start of the app,
/// as the pinned AccountLifecycle.swift plans and runs them.
@Suite(.serialized) struct PlainContractExportLifecycle {
    private typealias L = AccountLifecycle
    private typealias T = AccountLifecyclePlanTests

    /// The tests of AccountLifecyclePlanTests that ask the planner itself. The others play a phone against a server; M6.2 ports them.
    private static let pinned: [(String, @Sendable (T) async throws -> Void)] = [
        ("signInPlansEnsureHeldAndWriteBeforeReleaseAndForget", { $0.signInPlansEnsureHeldAndWriteBeforeReleaseAndForget() }),
        ("signInRefusesDifferentAccountWithoutConfirmSwitch", { $0.signInRefusesDifferentAccountWithoutConfirmSwitch() }),
        ("confirmSwitchErasesOnlyAfterEnsureHeldAndForgetsOnlyAfterWriteSession", { $0.confirmSwitchErasesOnlyAfterEnsureHeldAndForgetsOnlyAfterWriteSession() }),
        ("confirmSwitchFromLiveSessionKeepsOldTokenPendingBeforeEraseAndWriteSession", { $0.confirmSwitchFromLiveSessionKeepsOldTokenPendingBeforeEraseAndWriteSession() }),
        ("signOutProtectsTokensBeforeKeepPendingEraseAndReleaseCheck", { $0.signOutProtectsTokensBeforeKeepPendingEraseAndReleaseCheck() }),
        ("signOutRevalidatesBeforeKeepPendingAndNeverAbortsAfterCommit", { $0.signOutRevalidatesBeforeKeepPendingAndNeverAbortsAfterCommit() }),
        ("deleteAccountRecordsPendingDeleteBeforeErase", { $0.deleteAccountRecordsPendingDeleteBeforeErase() }),
        ("writeSessionScopesPendingDeletesBeforeWritingSession", { $0.writeSessionScopesPendingDeletesBeforeWritingSession() }),
        ("unknownFactAbortsEveryDestructiveEventPlan", { $0.unknownFactAbortsEveryDestructiveEventPlan() }),
        ("endLocalAndSessionEndedArePlannedByAccountLifecycle", { try $0.endLocalAndSessionEndedArePlannedByAccountLifecycle() }),
        ("startFreshReadsDirectlyWithinLimitAndAsksFirstOnOverflow", { $0.startFreshReadsDirectlyWithinLimitAndAsksFirstOnOverflow() }),
        ("answeredLiveTokenGetsListedNeverSignedOutDirectly", { $0.answeredLiveTokenGetsListedNeverSignedOutDirectly() }),
        ("answeredCheckVerdictsHandleAccountDeletedExpiredAndProof", { $0.answeredCheckVerdictsHandleAccountDeletedExpiredAndProof() }),
        ("answeredAccountDeletedRequiresMatchingSessionTokenIDOrLegacyFile", { $0.answeredAccountDeletedRequiresMatchingSessionTokenIDOrLegacyFile() }),
        ("anEndedReplyForTheActiveCheckWithRemovedPlansTheJoinedKeyRevocation", { $0.anEndedReplyForTheActiveCheckWithRemovedPlansTheJoinedKeyRevocation() }),
        ("anEndedReplyForAVaultTokenWithoutAKnownAccountPlansNoRevocation", { $0.anEndedReplyForAVaultTokenWithoutAKnownAccountPlansNoRevocation() }),
        ("anEndedReplyWhoseTokenIsNotTheSessionsPlansNoRevocation", { $0.anEndedReplyWhoseTokenIsNotTheSessionsPlansNoRevocation() }),
        ("deleteAccountForAnotherGenerationPlansAccountOnlyWithoutErase", { $0.deleteAccountForAnotherGenerationPlansAccountOnlyWithoutErase() }),
        ("owedRebuildsMatchingCheckBeforeDeletingInvalidSession", { $0.owedRebuildsMatchingCheckBeforeDeletingInvalidSession() }),
        ("pendingDeleteCompletionBitsAndAbsenceRecomputation", { $0.pendingDeleteCompletionBitsAndAbsenceRecomputation() }),
        ("staleDeleteAccountPreservesIncompleteLocalErase", { $0.staleDeleteAccountPreservesIncompleteLocalErase() }),
        ("profilePhotoPresenceCountsTowardVerifiedLocalErasure", { $0.profilePhotoPresenceCountsTowardVerifiedLocalErasure() }),
        ("pendingFolderEraseBlocksOpenAndPlansEraseBeforeAdoptionAndOnStart", { $0.pendingFolderEraseBlocksOpenAndPlansEraseBeforeAdoptionAndOnStart() }),
        ("unreadableSessionFileBlocksOpenAndAdoptionWithoutPlanningErase", { $0.unreadableSessionFileBlocksOpenAndAdoptionWithoutPlanningErase() }),
        ("unreadableLocalFilesBlockOpenEraseAndAdoptionWithoutClearingDebt", { $0.unreadableLocalFilesBlockOpenEraseAndAdoptionWithoutClearingDebt() }),
        ("startWithAccountOnlyDebtAndOtherAccountsProofNeverWipesVault", { $0.startWithAccountOnlyDebtAndOtherAccountsProofNeverWipesVault() }),
        ("owedPlansInterruptedSignOutEraseBeforeDeletingSessionOrSigningOut", { $0.owedPlansInterruptedSignOutEraseBeforeDeletingSessionOrSigningOut() }),
        ("signOutConfirmedErasesInterruptedSignOutWithAbortBeforeDropPending", { $0.signOutConfirmedErasesInterruptedSignOutWithAbortBeforeDropPending() }),
        ("sessionAdoptionErasesInterruptedSignOutWithAbortBeforeWriteSession", { $0.sessionAdoptionErasesInterruptedSignOutWithAbortBeforeWriteSession() }),
        ("sessionAdoptionChecksJoinedKeyNotesAfterEraseAndBeforeWriteSession", { $0.sessionAdoptionChecksJoinedKeyNotesAfterEraseAndBeforeWriteSession() }),
        ("signOutConfirmedRecordsWordWithAbortBeforeDropPending", { $0.signOutConfirmedRecordsWordWithAbortBeforeDropPending() }),
        ("owedPlansAllCleanupsIndependentlyAndRespectsRowT9", { $0.owedPlansAllCleanupsIndependentlyAndRespectsRowT9() }),
        ("retryPendingSweepsWithAbortBeforeSigningOut", { $0.retryPendingSweepsWithAbortBeforeSigningOut() }),
        ("retryPendingReconcilesOrphansBeforeSigningOut", { $0.retryPendingReconcilesOrphansBeforeSigningOut() }),
        ("unreadablePendingListSignsOutItemsAndUnblocksAdoption", { $0.unreadablePendingListSignsOutItemsAndUnblocksAdoption() }),
    ]

    private static func kind(_ s: L.Step) -> String { String("\(s)".prefix { $0 != "(" }) }

    private static func grouped(_ all: [(L.State, L.Call)]) -> [(L.State, [L.Call])] {
        var out: [(L.State, [L.Call])] = []
        for (state, call) in all {
            if let i = out.firstIndex(where: { $0.0 == state }) { out[i].1.append(call) } else { out.append((state, [call])) }
        }
        return out
    }

    private static func walk(_ n: Int) -> (L.State, [L.Event]) {
        var dice = Dice(state: UInt64(n) &* 0xD134_2543_DE82_EF95)
        let tokens = [T.t1, T.t2, T.t3, T.t4], accounts = [T.a, T.b]
        var s = L.State(sessionEpoch: dice.next(5), vaultGeneration: dice.next(9))
        if !dice.one(in: 3) { s.session = .init(account: dice.of(accounts), tokenID: dice.one(in: 6) ? nil : T.t1, invalid: dice.one(in: 2), fileNamesSessionItem: !dice.one(in: 3)) }
        if !dice.one(in: 3) { s.sessionItemTokenID = dice.one(in: 4) ? T.t2 : T.t1 }
        if dice.one(in: 2) { s.checkTokenID = dice.of(tokens) }
        for t in tokens where dice.one(in: 2) { s.vault[t] = .init(dice.one(in: 2) ? .proof : .toAsk, dice.of(accounts + [ResetProofVault.unknownAccount])) }
        for t in tokens where dice.one(in: 5) { s.pendingList.append(t) }
        for t in tokens where dice.one(in: 5) { s.pendingItems.insert(t) }
        for t in tokens where dice.one(in: 6) { s.liveTokens.insert(t) }
        for a in accounts where dice.one(in: 5) { s.pendingDeletes[a] = .init(scope: dice.one(in: 2) ? .wholeVault : .accountOnly, localErased: dice.one(in: 2), secretsDeleted: dice.one(in: 3)) }
        s.pendingFolderErase = dice.one(in: 7)
        s.localFiles = .init(sessionFilePresent: s.session != nil, sessionFileAccount: s.session?.account, storeFilesPresent: dice.one(in: s.session == nil ? 5 : 2), profilePhotoPresent: dice.one(in: 6),
                             storeFilesUnreadable: dice.one(in: 20), profilePhotoUnreadable: dice.one(in: 25))
        if dice.one(in: 3) { s.unreadable.insert(dice.of(L.Fact.allCases)) }
        let token = dice.of(tokens), account = dice.of(accounts)
        let word: ResetProofVault.Word = dice.of([.no, .cannotSay, .proof(account, endedMs: 77)])
        let events: [L.Event] = [
            .signIn(account: account, tokenID: T.t4), .signOut, .confirmSwitch(to: account, tokenID: T.t4), .deleteAccount(account: account, askedGeneration: dice.one(in: 3) ? 9 : s.sessionEpoch), .endLocal,
            .sessionEnded(tokenID: T.t1, word: word, sessionSaved: dice.one(in: 2)), .startFresh, .retryPending, .signOutConfirmed(tokenID: token, word: dice.one(in: 3) ? nil : word),
            .answered(tokenID: token, word: dice.of([.live, .accountDeleted, .expired, .ended(word, reason: dice.of([nil, .removed, .replaced]))])),
        ]
        return (s, [.start, events[n % events.count], events[(n * 3 + 1 + n / 10) % events.count]])
    }

    /// Runs of the shared runner: which effect comes after which, and what one that fails does to the rest.
    private static func runs() async throws -> [ContractValue] {
        let session = L.State.Session(account: T.a, tokenID: T.t1, invalid: false, fileNamesSessionItem: true)
        let signedIn = L.State(session: session, sessionItemTokenID: T.t1, checkTokenID: T.t2, vault: [T.t1: .init(.toAsk, T.a), T.t2: .init(.toAsk, T.a)], sessionEpoch: 3, vaultGeneration: 5)
        let ended = L.State(session: .init(account: T.a, tokenID: T.t1, invalid: true, fileNamesSessionItem: false), checkTokenID: T.t1, vault: [T.t1: .init(.toAsk, T.a)], sessionEpoch: 4, vaultGeneration: 8)
        let owes = L.State(session: session, sessionItemTokenID: T.t1, vault: [T.t2: .init(.toAsk, T.a), T.t3: .init(.proof, T.a)], pendingList: [T.t4], pendingItems: [T.t4], sessionEpoch: 2, vaultGeneration: 6)
        var overflow = L.State(session: session, sessionItemTokenID: T.t1, sessionEpoch: 1)
        for i in UInt8(0)..<17 { overflow.vault[ID16(Data(repeating: 0x50 + i, count: 16))!] = .init(i % 8 == 0 ? .toAsk : .proof, T.a) }
        let gone = L.StatusReply.sessionInvalid(accountDeleted: true, bareNo: true, word: .no), bare = L.StatusReply.sessionInvalid(accountDeleted: false, bareNo: true, word: .no)
        let removed = L.StatusReply.sessionInvalid(accountDeleted: false, bareNo: false, word: .proof(T.a, endedMs: 55), reason: .removed)
        typealias Script = (name: String, state: L.State, event: L.Event, replies: [ID16: L.StatusReply], confirmed: [ID16: ResetProofVault.Word])
        let scripts: [Script] = [
            ("sign out", signedIn, .signOut, [:], [:]), ("switch to another account", signedIn, .confirmSwitch(to: T.b, tokenID: T.t4), [:], [:]), ("delete account", signedIn, .deleteAccount(account: T.a, askedGeneration: 3), [:], [:]),
            ("the session ended", signedIn, .sessionEnded(tokenID: T.t1, word: .no, sessionSaved: true), [:], [:]), ("start, nothing heard", owes, .start, [:], [:]), ("start, one is still live", owes, .start, [T.t2: .live, T.t3: bare], [T.t4: .cannotSay]),
            ("start after the session ended: the account is gone", ended, .start, [T.t1: gone], [:]), ("start after the session ended: expired", ended, .start, [T.t1: bare], [:]), ("start after the session ended: removed", ended, .start, [T.t1: removed], [:]),
            ("start fresh with more tokens than go in one request", overflow, .startFresh, [ID16(Data(repeating: 0x50, count: 16))!: bare], [:]), ("retry of a pending sign out", owes, .retryPending, [:], [T.t4: .proof(T.a, endedMs: 42)]),
        ]
        var out: [ContractValue] = []
        for script in scripts {
            // First with nothing that fails, then once for each effect of that run, failing.
            var fails: [String?] = [nil], i = 0
            while i < fails.count {
                let phone = ScriptedPhone(script.state, fails: Set([fails[i]].compactMap { $0 }), replies: script.replies, confirmed: script.confirmed)
                var threw = false
                do { try await L.run(script.event, on: phone) } catch is ScriptedPhone.Refused { threw = true }
                let lines = await phone.lines()
                if i == 0 {
                    var seen = Set<String>()
                    for line in lines where seen.insert(line).inserted {
                        if line.hasPrefix("do ") { fails.append(String(line.dropFirst(3))) }
                        if line.hasPrefix("prepare sign out ") { fails += [line, "no ticket " + line.dropFirst(17)] }
                    }
                }
                func reply(_ r: L.StatusReply) -> ContractValue {
                    switch r {
                    case .live: ["is": "live"]
                    case .sessionInvalid(let deleted, let bare, let word, let reason): ["is": "session invalid", "account_deleted": .bool(deleted), "bare_no": .bool(bare), "verdict": .string(Say.word(word)), "reason": Say.reason(reason)]
                    }
                }
                out.append([
                    "name": .string(script.name), "fails": ContractValue(fails[i]), "state": Say.state(script.state), "event": Say.event(script.event),
                    "replies": .object(script.replies.sorted { $0.key < $1.key }.map { (Say.id($0.key), reply($0.value)) }),
                    "confirmed": .object(script.confirmed.sorted { $0.key < $1.key }.map { (Say.id($0.key), .string(Say.word($0.value))) }),
                    "does": ContractValue(lines), "ends": .string(threw ? "stopped by it" : "done"),
                ])
                i += 1
            }
        }
        return out
    }

    private static func words() -> [ContractValue] {
        var out: [ContractValue] = [true, false].map { active in .object([("reply", "live"), ("is_active_check", .bool(active)), ("means", .object(Say.word(L.resolveStatusWord(from: .live, isActiveCheck: active))))]) }
        for active in [true, false] {
            for deleted in [true, false] {
                for bare in [true, false] {
                    for word in [ResetProofVault.Word.no, .cannotSay, .proof(T.a, endedMs: 55)] {
                        for reason in [L.EndReason?.none, .removed, .replaced, .accountDeleted] {
                            let means = L.resolveStatusWord(from: .sessionInvalid(accountDeleted: deleted, bareNo: bare, word: word, reason: reason), isActiveCheck: active)
                            out.append(["reply": "session invalid", "account_deleted": .bool(deleted), "bare_no": .bool(bare), "verdict": .string(Say.word(word)), "reason": Say.reason(reason), "is_active_check": .bool(active), "means": .object(Say.word(means))])
                        }
                    }
                }
            }
        }
        return out
    }

    @Test func write() async throws {
        var kinds = Set<String>(), ids = Set(Say.known.map(\.1)), count = 0
        func value(_ name: String, _ all: [(L.State, L.Call)]) -> [ContractValue] {
            for (state, call) in all {
                count += 1
                ids.formUnion(state.vault.keys)
                switch call {
                case .plan(_, let steps), .owed(let steps): for s in steps { kinds.insert(Self.kind(s.step)) }
                default: break
                }
            }
            return Self.grouped(all).map { state, calls in ["name": .string(name), "state": Say.state(state), "calls": .array(calls.map(Say.call))] }
        }
        var tests: [ContractValue] = [], walks: [ContractValue] = []
        for (name, test) in Self.pinned {
            let notes = L.Notes()
            try await L.$notes.withValue(notes) { try await test(T()) }
            let all = notes.all.withLock { $0 }
            try Contract.require(!all.isEmpty, "\(name) asked the planner nothing")
            tests += value(name, all)
        }
        let fromTests = count
        for n in 1...160 {
            let (state, events) = Self.walk(n), notes = L.Notes()
            L.$notes.withValue(notes) {
                _ = L.owed(state)
                for e in events { _ = L.plan(state, e) }
                _ = L.hasPendingFolderErase(in: state)
                _ = L.hasOwnerlessLocalFiles(in: state)
                for (a, r) in state.pendingDeletes { _ = L.isLocallyErased(for: a, record: r, in: state) }
            }
            // A dictionary has no order of its own.
            let all = notes.all.withLock { $0 }.sorted { a, b in
                guard case .locallyErased(let x, _, _) = a.1, case .locallyErased(let y, _, _) = b.1 else { return false }
                return x < y
            }
            walks += value("walk \(n)", all)
        }
        let all: Set = [
            "fail", "sweep", "ensureHeld", "deleteInvalidSession", "scopePendingDeletes", "recordPendingDelete", "confirmLocalErased", "checkJoinedKeyNotes", "revokeJoinedKey", "writeSession", "keepCheck", "releaseCheck",
            "dropCheck", "forget", "keepPending", "listOrphan", "askStatus", "recordAnswer", "signOutOnServer", "dropPending", "revalidateErase", "erase", "deleteEverything", "readStartFreshTokens",
        ]
        try Contract.require(kinds == all, "steps that no plan has: \(all.subtracting(kinds).sorted()), and new ones: \(kinds.subtracting(all).sorted())")
        let runs = try await Self.runs()
        for i in UInt8(0)..<17 { ids.insert(ID16(Data(repeating: 0x50 + i, count: 16))!) }
        let raw = Contract.testKey("lifecycle session token")
        try Contract.write("messages/lifecycle/account-lifecycle.json", [
            "_note": .string("""
                AccountLifecycle.swift of iOS. 'tests' is what the pinned AccountLifecyclePlanTests ask, by the name of the test, with their own checks passed; 'walks' are states of SplitMix64, the seed of walk n is n times d1342543de82ef95. \
                A state has only the members that are not empty. Accounts are a and b, tokens t1 to t4 and x with two digits; 'ids' has their bytes. A step is its words, then what happens when it fails: 'abort' ends the plan, 'go on' leaves it owed. \
                'runs' is what the shared runner asks of a phone, in order, with one effect that fails each time ('fails'), or none; the phone's state never changes in a run. 'words' is what an answer of /v1/account/status means. Epochs and generations are counters.
                """),
            "ids": .object(ids.sorted { Say.id($0) < Say.id($1) }.map { (Say.id($0), ContractValue($0.bytes)) }),
            "send_limit": ContractValue(ResetProofName.sendLimit),
            "token_ids": .array([raw, raw.prefix(31), raw + [0]].map { ["token": ContractValue($0), "id": L.tokenID(of: Data($0)).map { ContractValue($0.bytes) } ?? .null] }),
            "tests": .array(tests), "walks": .array(walks), "runs": .array(runs), "words": .array(Self.words()),
        ])
        print("lifecycle: \(Self.pinned.count) pinned tests with \(fromTests) questions, \(count - fromTests) of walks, \(runs.count) runs")
    }
}
