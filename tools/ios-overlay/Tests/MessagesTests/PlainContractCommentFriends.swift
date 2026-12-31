// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Messages
import Testing

/// `messages/comment-friends-lookup.json`: which comments the phone asks the server about, to find the friends among their authors.
@Suite struct PlainContractExportCommentFriends {
    private struct Fixed: RandomNumberGenerator {      // SplitMix64
        var bits: UInt64
        mutating func next() -> UInt64 {
            bits &+= 0x9E37_79B9_7F4A_7C15
            var z = bits
            z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
            z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
            return z ^ (z >> 31)
        }
    }

    @Test func write() throws {
        func id(_ n: Int) -> UUID { UUID(uuidString: String(format: "%08X-0000-4000-8000-000000000000", n))! }
        func entry(_ n: Int, _ tag: Int) -> CommentIndexEntry { .init(tag: UInt32(tag), id: id(n)) }
        let count = FixedChoices.commentFriendsLookup, many = (1...30).map { entry($0, $0) }
        let cases: [(String, [CommentIndexEntry], [Int])] = [
            ("no friends", many, []), ("two friends", many, [3, 20]), ("exactly as many friends as places", many, Array(1...count)), ("more friends than places", many, Array(1...(count + 4))), ("a friend who is not there", many, [99]), ("one tag too few", Array(many.prefix(count - 1)), [1]), ("just enough tags", Array(many.prefix(count)), [1]),
            ("many comments by few authors", (1...40).map { entry($0, $0 % (count - 1)) }, [1]), ("a friend with several comments: the first one counts", [entry(100, 7), entry(101, 7)] + many, [7]), ("empty", [], [1]),
        ]
        let out: [ContractValue] = try cases.map { name, index, friends in
            let tags = Set(friends.map { UInt32($0) }), newest = Dictionary(index.map { ($0.tag, $0.id) }, uniquingKeysWith: { a, _ in a })
            var must: Set<UUID>?, sizes: Set<Int> = [], none = 0
            for seed in 0..<50 {
                var random = Fixed(bits: UInt64(seed))
                guard let picked = CommentFriends.lookup(index: index, friendTags: tags, using: &random) else { none += 1; continue }
                sizes.insert(picked.count)
                must = must.map { $0.intersection(picked) } ?? Set(picked)
                try Contract.require(Set(picked).count == picked.count && picked.allSatisfy { newest.values.contains($0) }, "\(name): an id twice, or one that is not an author's newest")
            }
            try Contract.require(none == 0 || none == 50, "\(name): only sometimes an answer")
            return ["name": .string(name), "index": .array(index.map { ["tag": ContractValue(UInt64($0.tag)), "id": .string($0.id.uuidString)] }), "friend_tags": .array(friends.map { ContractValue($0) }), "asks": .bool(none == 0), "ids": sizes.first.map { ContractValue($0) } ?? .null, "always": ContractValue((must ?? []).map(\.uuidString).sorted())]
        }
        let people = ["11111111-2222-4333-8444-555555555555", "AAAAAAAA-BBBB-4CCC-8DDD-EEEEEEEEEEEE", "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", "x"]
        try Contract.write("messages/comment-friends-lookup.json", [
            "_note": "The rest of the ids is chosen at random, and so is their order. always: the ids that were in each of 50 tries. ids: how many are asked for. Every id is the first one of its tag in the index. asks false: nothing is asked. tags: an author's tag on a site, null for an account that is no id.",
            "count": ContractValue(count), "cases": .array(out),
            "tags": .array(["example.com", "xn--bcher-kva.de"].flatMap { host in people.map { p in ["host": .string(host), "account": .string(p), "tag": CommentFriends.tag(host: host, accountID: p).map { ContractValue(UInt64($0)) } ?? .null] } }),
        ])
    }
}
