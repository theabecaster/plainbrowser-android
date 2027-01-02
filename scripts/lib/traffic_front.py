"""The servers of the traffic session (docs/plan/01, 2.4), all on 127.0.0.1 and all counted from their side:

  server  one origin that stands for Plain's own: /v1 goes on to the pinned Go server, /<BUCKET>/ is its file store, played here
  sites   the pages, icons and files of the open web
  trap    where nobody may connect: a private address that a link leads to

What is kept of a request: its method, its path without the query, its user agent, the names of its cookies, the page it names without the query, whether it carried an
account or Plain's name, and whether a page's engine sent it. Never a value or a body.
"""
import base64
import hashlib
import http.client
import http.server
import json
import threading
import time
import urllib.parse
from collections import namedtuple
from xml.sax.saxutils import escape

BUCKET = "plain-traffic"
ICON = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
FILE = bytes(range(256)) * 64
SITE = {
    "/page": ("text/html; charset=utf-8", b"<!doctype html><title>A page</title><link rel=icon href=/icon.png><p>A page"),
    "/icon.png": ("image/png", ICON), "/favicon.ico": ("image/png", ICON),
    "/file.bin": ("application/octet-stream", FILE),
}
# Pages of files. The link covers the page, so a touch anywhere follows it, and it leads to the next file after each.
LED = ("/saved.bin", "/moved.bin", "/again.bin", "/cut.bin", "/away.bin")
DOWNLOADS = {"/downloads": ("regular", LED), "/private": ("private", LED)}
LINKS = """<!doctype html><title>Files</title><a style="position:fixed;inset:0">A file</a><script>
const files = %s, link = document.links[0] || document.querySelector("a"); link.href = files.shift(); link.onclick = () => setTimeout(() => { if (files.length) link.href = files.shift() })</script>"""
FILES = {"/saved.bin", "/moved-to.bin", "/again.bin", "/again-to.bin", "/cut.bin", "/away.bin"}
COMMENT_READS = {"/v1/comments/" + word for word in ("read", "hidden", "replies", "get", "one")}
HOP = {"connection", "keep-alive", "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade", "host", "content-length"}

# engine: a page's engine sent it. It says so in every request to a secure address or to this computer, and no client of Plain's has those words.
Seen = namedtuple("Seen", "listener method path cookie authorization plain_client agent engine cookies referrer", defaults=(False, (), None))


class Counts:
    """What arrived since the last [reset]."""

    def __init__(self):
        self.lock = threading.Lock()
        self.reset()

    def reset(self):
        with self.lock:
            self.connections, self.requests = {}, []

    def connected(self, listener):
        with self.lock:
            self.connections[listener] = self.connections.get(listener, 0) + 1

    def saw(self, seen):
        with self.lock:
            self.requests.append(seen)

    def taken(self):
        with self.lock:
            return dict(self.connections), list(self.requests)


class Listener(http.server.ThreadingHTTPServer):
    daemon_threads = True
    address_family = 2                      # 127.0.0.1, as adb reverse reaches it

    def __init__(self, name, counts, handler, port=0):
        self.name, self.counts = name, counts
        super().__init__(("127.0.0.1", port), handler)
        self.port = self.server_address[1]
        threading.Thread(target=self.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True).start()

    def process_request(self, request, address):
        self.counts.connected(self.name)
        super().process_request(request, address)

    def handle_error(self, request, address):
        pass                                # a phone that hangs up is no fault of the server's

    def end(self):
        self.shutdown()
        self.server_close()


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 60

    def log_message(self, *_):
        pass

    def __getattr__(self, name):
        # Python looks for a method of ours, and answers by itself when there is none. A request counts whatever it calls itself.
        if name.startswith("do_"):
            return self.unknown
        raise AttributeError(name)

    def unknown(self):
        self.note()
        self.close_connection = True
        self.say(501)

    def send_error(self, code, *more, **also):
        """What came is no request that anybody can read."""
        self.server.counts.saw(Seen(self.server.name, "?", "", False, False, False, ""))
        super().send_error(code, *more, **also)

    def note(self, authorization=None):
        """[authorization]: whether an account came along, where the header may be the store's own signature."""
        has = self.headers.get
        self.server.counts.saw(Seen(
            self.server.name, self.command, self.path.split("?")[0], has("Cookie") is not None,
            has("Authorization") is not None if authorization is None else authorization, has("Plain-Client") is not None, has("User-Agent") or "",
            self.is_engine(), tuple(sorted(pair.split("=")[0].strip() for pair in (has("Cookie") or "").split(";") if pair.strip())), self.referrer(),
        ))

    def referrer(self):
        """Of this origin the path alone, of any other the origin too. None: no page was named."""
        said = self.headers.get("Referer")
        at = urllib.parse.urlsplit(said or "")
        return None if said is None else at.path if at.netloc == self.headers.get("Host") else f"{at.scheme}://{at.netloc}{at.path}"

    def is_engine(self):
        return self.headers.get("Sec-Fetch-Mode") is not None

    def body(self):
        return self.rfile.read(int(self.headers.get("Content-Length") or 0))

    def say(self, status, body=b"", kind="text/plain", more=()):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        for name, value in more:
            self.send_header(name, value)
        if not any(name.lower() == "content-length" for name, _ in more):
            self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)


class Sites(Handler):
    def do_GET(self):
        self.note()
        self.body()
        path = self.path.split("?")[0]
        if path in DOWNLOADS:
            cookie, files = DOWNLOADS[path]
            return self.say(200, (LINKS % json.dumps(files)).encode(), "text/html; charset=utf-8", [("Set-Cookie", f"{cookie}=1; Path=/")])
        # The engine is given each file. Plain, which asks once more, is led on, cut off, or sent where nobody may go.
        onward = {"/moved.bin": "/moved-to.bin"}.get(path) or not self.is_engine() and {"/again.bin": "/again-to.bin", "/away.bin": self.server.trap}.get(path)
        if onward:
            return self.say(302, more=[("Location", onward)])
        if path in FILES:
            whole = path != "/cut.bin" or self.is_engine()
            self.close_connection = not whole
            return self.say(200, FILE if whole else FILE[:len(FILE) // 2], "application/octet-stream", [("Content-Disposition", "attachment"), ("Content-Length", str(len(FILE)))])
        kind, body = SITE.get(path, (None, b""))
        self.say(200 if kind else 404, body, kind or "text/plain")

    do_HEAD = do_POST = do_PUT = do_GET


class Trap(Handler):
    def do_GET(self):
        self.note()
        self.body()
        self.say(200, b"nobody should read this")

    do_HEAD = do_POST = do_PUT = do_GET


class Store:
    """As much of an S3 store as the pinned server's own client asks for (server/internal/bucket/s3.go). tools/traffic/store_test.go holds the two together."""

    def __init__(self):
        self.lock, self.objects = threading.Lock(), {}

    def answer(self, handler):
        address = urllib.parse.urlsplit(handler.path)
        key = urllib.parse.unquote(address.path[len(BUCKET) + 1:]).lstrip("/")
        query = urllib.parse.parse_qs(address.query, keep_blank_values=True)
        signature = handler.headers.get("Authorization", "")
        own = signature.startswith("AWS4-HMAC-SHA256 ")
        if not own:                         # the server's own requests are signed in the header and are not the app's traffic
            handler.note()
        body = handler.body()
        if not own and "X-Amz-Signature" not in query:
            return self.error(handler, 403, "AccessDenied")
        with self.lock:
            return getattr(self, handler.command.lower())(handler, key, query, body, own)

    @staticmethod
    def error(handler, status, code):
        handler.say(status, f"<Error><Code>{code}</Code></Error>".encode(), "application/xml")

    @staticmethod
    def digest(body):
        return base64.b64encode(hashlib.sha256(body).digest()).decode()

    def put(self, handler, key, query, body, own):
        source = handler.headers.get("x-amz-copy-source")
        if source and own:
            found = self.objects.get(urllib.parse.unquote(source).split("/", 2)[2])
            if not found:
                return self.error(handler, 404, "NoSuchKey")
            self.objects[key] = found
            return handler.say(200, b"<CopyObjectResult></CopyObjectResult>", "application/xml")
        if handler.headers.get("x-amz-checksum-sha256") != self.digest(body):
            return self.error(handler, 400, "BadDigest")
        self.objects[key] = (body, time.time())
        handler.say(200)

    def get(self, handler, key, query, body, own):
        if own and not key:
            rows = "".join(
                f"<Contents><Key>{escape(name)}</Key><Size>{len(data)}</Size><LastModified>{time.strftime('%Y-%m-%dT%H:%M:%S.000Z', time.gmtime(at))}</LastModified></Contents>"
                for name, (data, at) in sorted(self.objects.items()) if name.startswith(query.get("prefix", [""])[0])
            )
            return handler.say(200, f"<ListBucketResult><IsTruncated>false</IsTruncated>{rows}</ListBucketResult>".encode(), "application/xml")
        if key not in self.objects:
            return self.error(handler, 404, "NoSuchKey")
        data, at = self.objects[key]
        handler.say(200, data, "application/octet-stream", [("Last-Modified", time.strftime("%a, %d %b %Y %H:%M:%S GMT", time.gmtime(at))), ("x-amz-checksum-sha256", self.digest(data))])

    head = get

    def delete(self, handler, key, query, body, own):
        self.objects.pop(key, None)
        handler.say(204, more=[("Content-Length", "0")])

    def post(self, handler, key, query, body, own):
        self.error(handler, 405, "MethodNotAllowed")


class Front(Handler):
    """Plain's own server as the app sees it. [upstream] is the port of the Go server; without one, /v1 answers 503."""

    def do_GET(self):
        if self.path.startswith(f"/{BUCKET}/") or self.path.split("?")[0] == f"/{BUCKET}":
            return self.server.store.answer(self)
        self.note()
        body = self.body()
        if not self.path.startswith("/v1/") or not self.server.upstream:
            return self.say(503 if self.path.startswith("/v1/") else 404)
        onward = http.client.HTTPConnection("127.0.0.1", self.server.upstream, timeout=60)
        try:
            headers = {name: value for name, value in self.headers.items() if name.lower() not in HOP}
            onward.request(self.command, self.path, body if body or self.command in ("POST", "PUT") else None, headers)
            answer = onward.getresponse()
            self.send_response_only(answer.status, answer.reason)
            for name, value in answer.getheaders():
                if name.lower() not in HOP:
                    self.send_header(name, value)
            # The event stream has no length: what comes goes on at once, and the end of the connection is its end.
            if answer.length is not None:
                self.send_header("Content-Length", str(answer.length))
            else:
                self.send_header("Connection", "close")
                self.close_connection = True
            self.end_headers()
            while self.command != "HEAD":
                piece = answer.read1(65536)
                if not piece:
                    break
                self.wfile.write(piece)
                self.wfile.flush()
        except (OSError, http.client.HTTPException):
            self.close_connection = True
        finally:
            onward.close()

    do_HEAD = do_POST = do_PUT = do_DELETE = do_GET


class Servers:
    """All three, for one session. The app is told `address("server")`."""

    def __init__(self):
        self.counts = Counts()
        self.all = {"server": Listener("server", self.counts, Front), "sites": Listener("sites", self.counts, Sites), "trap": Listener("trap", self.counts, Trap)}
        self.store = self.all["server"].store = Store()
        # Another name for this computer, as a site that leads into somebody's network would give it.
        self.all["sites"].trap = f"http://localhost:{self.port('trap')}/"
        self.pass_on_to(None)

    def pass_on_to(self, port):
        self.all["server"].upstream = port

    def port(self, name):
        return self.all[name].port

    def host(self, name):
        return f"127.0.0.1:{self.port(name)}"

    def address(self, name):
        return "http://" + self.host(name)

    def bucket(self):
        """What the pinned server is told about its store."""
        return {"PLAIN_BUCKET_ENDPOINT": self.address("server"), "PLAIN_BUCKET_NAME": BUCKET, "PLAIN_BUCKET_ACCESS_KEY_ID": "test",
                "PLAIN_BUCKET_SECRET_ACCESS_KEY": "only-a-test", "PLAIN_BUCKET_PATH_STYLE": "1"}

    def end(self):
        for listener in self.all.values():
            listener.end()


def client_of(seen):
    """Which of Plain's clients a request to its own server can only have come from. None for a site: there the part says it."""
    if seen.listener != "server":
        return None
    if seen.path.startswith(f"/{BUCKET}/"):
        return "transfer"
    return "commentsRead" if seen.path in COMMENT_READS else "reports" if seen.path == "/v1/ai-reports" else "api"
