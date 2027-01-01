// Android's (tools/ios-overlay/), not Plain for iOS's. scripts/ios-overlay.sh builds it with the pinned PlainUITests/Support/TestServer.swift
// as a Mac Catalyst program, in .ios-ref/. It starts that server, asks it for every route and saves the answers: contract/test-pages/.
import CryptoKit
import Foundation

struct Ask { let when: String?, request: String, headers: [String] }

struct Answer {
    let status: String, headers: [(String, String)], body: Data
    /// What Content-Length promised, when the server closed the connection before.
    let cut: Int?
    var description: String { status + headers.map { "\($0.0): \($0.1)" }.joined(separator: "\n") + SHA256.hash(data: body).description + "\(cut ?? 0)" }
}

/// The answer as it is on the wire, read to its end: URLSession would follow redirects and hide a header.
func ask(_ port: UInt16, _ a: Ask) throws -> Answer {
    let s = socket(AF_INET, SOCK_STREAM, 0)
    defer { close(s) }
    var address = sockaddr_in()
    address.sin_family = sa_family_t(AF_INET)
    address.sin_port = port.bigEndian
    address.sin_addr.s_addr = inet_addr("127.0.0.1")
    let joined = withUnsafePointer(to: &address) { $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { connect(s, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) } }
    try Contract.require(joined == 0, "\(a.request): no connection")
    var limit = timeval(tv_sec: 60, tv_usec: 0)
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &limit, socklen_t(MemoryLayout<timeval>.size))
    let text = Data((["GET \(a.request) HTTP/1.1", "Host: localhost:\(port)"] + a.headers).joined(separator: "\r\n").utf8) + Data("\r\n\r\n".utf8)
    try Contract.require(text.withUnsafeBytes { send(s, $0.baseAddress!, $0.count, 0) } == text.count, "\(a.request): not sent")
    var data = Data(), buffer = [UInt8](repeating: 0, count: 1 << 16)
    while true {
        let n = recv(s, &buffer, buffer.count, 0)
        if n == 0 { break }
        // The server cancels a connection to cut an answer; what came before stays.
        if n < 0 { try Contract.require(errno == ECONNRESET, "\(a.request): no answer (\(errno))"); break }
        data.append(contentsOf: buffer[0 ..< n])
    }
    guard let end = data.range(of: Data("\r\n\r\n".utf8)), let head = String(data: data[..<end.lowerBound], encoding: .utf8) else { throw Contract.Failure("\(a.request): no header") }
    let lines = head.components(separatedBy: "\r\n")
    try Contract.require(lines[0].hasPrefix("HTTP/1.1 "), "\(a.request): \(lines[0])")
    var length: Int?, headers: [(String, String)] = []
    for line in lines.dropFirst() {
        let parts = line.split(separator: ":", maxSplits: 1).map { $0.trimmingCharacters(in: .whitespaces) }
        try Contract.require(parts.count == 2, "\(a.request): \(line)")
        if parts[0] == "Content-Length" { length = Int(parts[1]) } else { headers.append((parts[0], parts[1].replacingOccurrences(of: ":\(port)", with: ":{{port}}"))) }
    }
    var body = Data(data[end.upperBound...])
    let whole = body.count == length
    if a.request.hasPrefix("/dl/report.pdf") { undate(&body) }
    if let page = String(data: body, encoding: .utf8), page.contains(":\(port)") { body = Data(page.replacingOccurrences(of: ":\(port)", with: ":{{port}}").utf8) }
    try Contract.require(whole || a.request.hasPrefix("/dl/flaky"), "\(a.request): the answer is not whole")
    return Answer(status: String(lines[0].dropFirst(9)), headers: headers, body: body, cut: whole ? nil : length)
}

let endings = ["text/html": "html", "application/javascript": "js", "image/svg+xml": "svg", "text/plain": "txt", "video/mp4": "mp4", "application/pdf": "pdf"]

func name(_ request: String, _ when: String?, _ answer: Answer) -> String {
    let path = request.split(separator: "?", maxSplits: 1).map(String.init)
    let stem = (path[0] + (path.count > 1 ? "-" + path[1] : ""))
    let clean = String(stem.dropFirst().map { $0.isASCII && ($0.isLetter || $0.isNumber || ".-_".contains($0)) ? $0 : "-" }).trimmingCharacters(in: ["-"])
    let type = answer.headers.first { $0.0 == "Content-Type" }?.1.split(separator: ";").first.map(String.init) ?? ""
    let given = (path[0] as NSString).pathExtension
    let ending = ["html", "php", ""].contains(given) || path[0].hasPrefix("/post/") || path[0].hasPrefix("/carrier/") ? endings[type] ?? "bin" : given
    let base = clean.hasSuffix("." + ending) ? String(clean.dropLast(ending.count + 1)) : clean
    return base + (when.map { "-" + $0.replacingOccurrences(of: " ", with: "-") } ?? "") + "." + ending
}

/// A PDF holds the system it was made on, the moment and an id. Each letter and digit of them becomes 0, so no offset in the file moves.
func undate(_ pdf: inout Data) {
    let text = NSString(string: String(data: pdf, encoding: .isoLatin1)!)
    let found = try! NSRegularExpression(pattern: #"\(D:([^)]*)\)|<([0-9a-f]{32})>|\(macOS Version ([^ ]+ \\\(Build [^\\]+)\\\)"#)
        .matches(in: text as String, range: NSRange(location: 0, length: text.length))
    for match in found {
        for i in 1 ..< match.numberOfRanges where match.range(at: i).location != NSNotFound {
            for at in match.range(at: i).location ..< NSMaxRange(match.range(at: i)) {
                let c = UnicodeScalar(pdf[pdf.startIndex + at])
                if c.properties.isAlphabetic || ("0" ... "9").contains(c) { pdf[pdf.startIndex + at] = UInt8(ascii: "0") }
            }
        }
    }
}

/// Every route that the source of the server names, and an example for each one that takes more. A new kind of route stops the run.
func requests(in source: String) throws -> [String] {
    let examples = [
        "/tab": ["/tab1", "/tab2", "/tab9", "/tabs"], "/titled": ["/titled1", "/titled2"], "/longtitle": (1 ... 5).map { "/longtitle\($0)" },
        "/carrier/": ["/carrier/www.ups.com/track"], "/post/": ["ABC123", "GONE99", "LONG123", "SHORT123", "WAIT123"].map { "/post/www.instagram.com/p/\($0)/" }
            + ["/post/x.com/plain/status/20"] + ["7255379108241198378", "7000000000000000000"].map { "/post/www.tiktok.com/@plain/video/\($0)" },
        "/embed/": ["instagram/ABC123", "instagram/GONE99", "instagram/LONG123", "instagram/SHORT123", "instagram/WAIT123", "x/20",
                    "tiktok/7255379108241198378", "tiktok/7000000000000000000"].map { "/embed/" + $0 },
        "/place/": ["text", "short", "images", "columns"].map { "/place/" + $0 },
        "/echo": ["/echo", "/echo?q=plain&utm_source=test"], "/place-note?": ["/place-note?%7B%7D"], "/file.txt": ["/file.txt"], "/media-clip.mp4": ["/media-clip.mp4"],
        "/dl/": ["/dl/report.pdf?attachment", "/dl/nothing.txt"], "/slow": ["/slow"], "/held": ["/held", "/held-sheet.css"], "/held-style": ["/held-style"], "/held-link": ["/held-link"],
        "/held-dropped": ["/held-dropped"], "/held-later": ["/held-later"], "/heavy-tab": ["/heavy-tab1-900"], "/launch-slow": ["/launch-slow"],
        "/frameless-hop?": ["/frameless-hop?http://localhost/a"], "/frameless-hop-on?": ["/frameless-hop-on?http://localhost/a"],
    ]
    var found = Set(["/nothing", "/keep?set=1", "/long?reload=slow", "/frameless-link?http%3A%2F%2Flocalhost%2Fa", "/frameless-link?+http%3A%2F%2Flocalhost%2Fa",
                     "/frameless-short?http://localhost/a"])      // where /frameless-hop ends
    var prefixes = Set<String>(), files = 0
    for line in source.components(separatedBy: "\n").map({ $0.trimmingCharacters(in: .whitespaces) }) where !line.hasPrefix("//") {
        for match in line.matches(of: #/hasPrefix\("(/[^"]*)"\)/#) { prefixes.insert(String(match.1)) }
        for match in line.matches(of: #/path == "(/[^"]*)"/#) { found.insert(String(match.1)) }
        if line.hasPrefix("case \"") {
            for match in line.prefix(while: { $0 != ":" }).matches(of: #/"([^"]+)"/#) {
                let name = String(match.1)
                if name.hasPrefix("/") { found.insert(name) } else if name.contains(".") { found.insert("/dl/" + name); files += 1 }
            }
        }
        if line.contains("redirects = [") { for match in line.matches(of: #/"(/[^"]*)": /#) { found.insert(String(match.1)) } }
    }
    try Contract.require(prefixes == Set(examples.keys), "routes that begin with \(prefixes.symmetricDifference(examples.keys).sorted()) are new or gone: change the examples")
    try Contract.require(files > 10 && found.count > 100, "the source of the server is not read right: \(found.count) routes")
    return found.union(examples.values.joined()).sorted()
}

/// One request to a server of its own, so what that one counts never shows in another's answer. `twice` gives the second answer.
func first(_ a: Ask, twice: Bool) throws -> Answer {
    let server = try TestServer()
    try server.start()
    defer { server.stop() }
    if twice { _ = try once(server, a) }
    return try once(server, a)
}

func once(_ server: TestServer, _ a: Ask) throws -> Answer {
    if a.request.hasPrefix("/held-dropped") { server.stopDroppingHeld() }      // before, there is no answer to save
    if a.request.hasPrefix("/held") || a.request.hasPrefix("/embed/") { server.releaseHeld(after: 0.05) }
    return try ask(server.port, a)
}

/// What the server is asked: a name in the index, and the header lines after GET and Host.
struct Variant { let name: String, headers: [String] }

let phone = "User-Agent: Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/27.0 Mobile/15E148 Safari/604.1"
let desktop = "User-Agent: Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/27.0 Safari/605.1.15"
let variants = [Variant(name: "first", headers: [phone]), Variant(name: "desktop", headers: [desktop]),
                Variant(name: "reload", headers: [phone, "Cache-Control: no-cache", "Pragma: no-cache"]), Variant(name: "second", headers: [phone])]
let ranges = ["0-1", "100-199", "-100", "285000-", "0-99999999", "0-1,5-6", "99999999-", "x"].map { Variant(name: "range " + $0, headers: [phone, "Range: bytes=" + $0]) }

/// Several requests to one server, one after the other: what a page counts shows in another page.
let sequences: [(name: String, asks: [(String, String)])] = [
    ("the picture of /fresh", [("/fresh", "first"), ("/fresh.svg", "first"), ("/fresh", "second"), ("/fresh.svg", "reload"), ("/fresh", "reload")]),
    ("the loads of /count and /long-count", [("/count", "first"), ("/long-count", "first"), ("/count", "second"), ("/long-count", "second")]),
    ("the notes of /place-note", [("/place-note?%7B%22y%22%3A1%7D", "first"), ("/place-note?a%20b", "first"), ("/place-note?%zz", "first"), ("/place-note?a%20b", "first")]),
    ("a download that is cut once", [("/dl/flaky.zip", "first"), ("/dl/flaky.zip", "second"), ("/dl/flaky.zip", "second")]),
]

/// The server's state and time that no saved answer shows. The text is in the pinned source, or the run stops.
let byHand: [(String, String)] = [
    ("/slow... answers after 8 s", #"path.hasPrefix("/slow") ? 8 : 0"#),
    ("/launch-slow... answers after 5 s from the second request on", #"if path.hasPrefix("/launch-slow"), self.slowLaunches > 1 { delay = 5 }"#),
    ("""
        a request with reload=slow in it answers after 3 s from the second one on. All paths count together, in one counter of the server. Not counted and not late: \
        /media-clip.mp4..., /dl/... and the redirects, which are answered before. A /held... one counts, but only its release or its 600 s say when it is answered; a \
        /slow... or /launch-slow... one that is late for this waits 3 s and no longer
        """, "if path.contains(\"reload=slow\") {\nself.slowReloads += 1\nif self.slowReloads > 1 { delay = 3 }\n}\nlet send: @Sendable () -> Void = {"),
    ("/held-style... and /held-link... are not held. An /embed/... with WAIT123 or 7000000000000000000 in it is held as /held... is", """
        if path.hasPrefix("/held") && !path.hasPrefix("/held-style") && !path.hasPrefix("/held-link")
        || path.hasPrefix("/embed/") && (path.contains("WAIT123") || path.contains("7000000000000000000")) {
        if path
        """),
    ("/held-dropped... is closed without an answer until the test calls stopDroppingHeld; from then on it is held, and that answer is the saved one",
     "if path.hasPrefix(\"/held-dropped\"), self.dropsHeld { return connection.cancel() }"),
    ("the first /held-later... of a server is answered at once, the later ones are held",
     "if path.hasPrefix(\"/held-later\"), self.answersNextHeld {\nself.answersNextHeld = false\nreturn send()\n}"),
    ("a request that is held never waits for reload=slow", "return send()\n}\nself.heldCount += 1\nlet id = self.heldCount\nself.held[id] = send"),
    ("/held... answers when the test releases it", "func releaseHeld(after seconds: Double)"),
    ("/held... answers by itself after 600 s", "heldLimit: Double = 600"),
    ("/dl/big.zip comes in 60 parts, one each 0.1 s", "chunks = 60\npause = 0.1"),
    ("/dl/slow.zip comes in 120 parts, one each 0.25 s", "chunks = 120\npause = 0.25"),
    ("/dl/flaky.zip comes in 20 parts, one each 0.1 s; the first answer ends after 6", "chunks = 20\npause = 0.1\nflakyLoads += 1\nif flakyLoads == 1 { stopAfter = 6 }"),
]

func run() throws {
    let out = try Contract.folder("PLAIN_CONTRACT_OUT")
    let source = try String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8), requests = try requests(in: source)
    let trimmed = source.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.joined(separator: "\n")
    for (what, text) in byHand { try Contract.require(trimmed.contains(text), "the source does not say any more that \(what)") }
    let asks = requests.flatMap { r in (variants + (r == "/media-clip.mp4" ? ranges : [])).map { Ask(when: $0.name, request: r, headers: $0.headers) } }
    let results = Results(count: asks.count)
    let group = DispatchGroup(), slots = DispatchSemaphore(value: 40)
    for (i, a) in asks.enumerated() {
        slots.wait()
        group.enter()
        Thread.detachNewThread { [group] in
            results.set(i, Result { try first(a, twice: a.when == "second") })
            slots.signal()
            group.leave()
        }
    }
    group.wait()

    var files: [String: Data] = [:]
    /// The answer for the index; its body goes to a file. A body that is there already under one of `known` names is not saved again.
    func entry(_ r: String, _ when: String?, _ answer: Answer, known: [String] = []) throws -> [(String, ContractValue)] {
        var e: [(String, ContractValue)] = [("status", .string(answer.status)), ("headers", .array(answer.headers.map { ["name": .string($0.0), "value": .string($0.1)] }))]
        let body = answer.body
        if let cut = answer.cut {
            e.append(("cut", ["promised": ContractValue(cut), "sent": ContractValue(body.count)]))
        } else if body.count > 1_000_000 {
            try Contract.require(body.allSatisfy { $0 == 0 }, "\(r): a large body that is not zeros")
            e.append(("body", ["byte": 0, "count": ContractValue(body.count)]))
        } else if when?.hasPrefix("range") == true {
            e.append(("body", ["count": ContractValue(body.count), "sha256": ContractValue(Data(SHA256.hash(data: body)))]))
        } else if !body.isEmpty {
            let file = known.first { files[$0] == body } ?? name(r, when, answer)
            try Contract.require(files.updateValue(body, forKey: file).map { $0 == body } ?? true, "\(file): two routes, one name")
            e.append(("body", ["file": .string(file)]))
        }
        return e
    }

    var routes: [ContractValue] = [], bodies: [String: [String]] = [:], i = 0
    for r in requests {
        var entries: [ContractValue] = [], same: [String] = [], firstOne: Answer?
        while i < asks.count, asks[i].request == r {
            let answer = try results.get(i), when = asks[i].when!
            i += 1
            if firstOne?.description == answer.description { same.append(when); continue }
            let e = try entry(r, firstOne == nil ? nil : when, answer)
            if firstOne == nil { firstOne = answer }
            if !answer.body.isEmpty, answer.body.count <= 1_000_000, !when.hasPrefix("range") { bodies[r, default: []].append(name(r, when == "first" ? nil : when, answer)) }
            entries.append(.object([("when", .string(when))] + e))
        }
        routes.append(["request": .string(r), "answers": .array(entries), "as_first": .array(same.map { .string($0) })])
    }

    var runs: [ContractValue] = []
    for (n, sequence) in sequences.enumerated() {
        let server = try TestServer()
        try server.start()
        defer { server.stop() }
        var steps: [ContractValue] = []
        for (at, (r, when)) in sequence.asks.enumerated() {
            let answer = try once(server, Ask(when: when, request: r, headers: variants.first { $0.name == when }!.headers))
            steps.append(.object([("request", .string(r)), ("when", .string(when))]
                + (try entry(r, "in-turn-\(n + 1)-\(at + 1)", answer, known: bodies[r] ?? [])) + [("places", ContractValue(server.places))]))
        }
        runs.append(["name": .string(sequence.name), "steps": .array(steps)])
    }

    for (file, data) in files { try data.write(to: out.appendingPathComponent(file), options: .withoutOverwriting) }
    try Contract.write("index.json", [
        "_note": """
            What the iPhone app's UI test server answers to each route, written by the pinned TestServer.swift. 'variants' are the exact header lines \
            of each kind of request, after GET. In 'routes' each request goes to a new server; 'second' is the same request once more. 'answers' \
            begins with the one to 'first'; another variant is there when its answer differs, else its name is in 'as_first'. 'in_turn' has \
            requests that go to one server one after the other, because pages share counters; 'places' is what the server has noted by then \
            (TestServer.places). 'by_hand' is what no saved answer can show. {{port}} is the server's own port, in bodies and headers. \
            Content-Length is left out: it is the length of the body. An answer with 'cut' promises more than it sends and closes. \
            In dl-report.pdf the system, the dates and the id are zeros.
            """,
        "variants": .object((variants + ranges).map { v in (v.name, ContractValue(["Host: localhost:{{port}}"] + v.headers)) }),
        "routes": .array(routes), "in_turn": .array(runs), "by_hand": .array(byHand.map { .string($0.0) }),
    ])
    print("pages: \(requests.count) requests, \(sequences.count) sequences, \(files.count) files")
}

final class Results: @unchecked Sendable {
    private let lock = NSLock()
    private var all: [Result<Answer, Error>?]
    init(count: Int) { all = Array(repeating: nil, count: count) }
    func set(_ i: Int, _ result: Result<Answer, Error>) { lock.withLock { all[i] = result } }
    func get(_ i: Int) throws -> Answer { try lock.withLock { all[i] }!.get() }
}

@main enum PlainContractPages {
    static func main() {
        do { try run() } catch { print("pages: \(error)"); exit(1) }
    }
}
