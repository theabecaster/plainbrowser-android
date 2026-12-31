package bucket

// Holds the store of the traffic session (scripts/lib/traffic_front.py) to what the pinned server's own client asks of one.
// `scripts/traffic-session.py --double` puts this file beside that client with `go test -overlay`; the pinned tree stays as it is.

import (
	"bytes"
	"context"
	"crypto/sha256"
	"errors"
	"io"
	"net/http"
	"os"
	"testing"
	"time"
)

func TestPlainTrafficStore(t *testing.T) {
	endpoint := os.Getenv("PLAIN_BUCKET_ENDPOINT")
	if endpoint == "" {
		t.Fatal("PLAIN_BUCKET_ENDPOINT is not set")
	}
	s, err := NewS3(S3Config{Endpoint: endpoint, Region: "auto", Bucket: os.Getenv("PLAIN_BUCKET_NAME"), AccessKey: "test", SecretKey: "only-a-test", PathStyle: true})
	if err != nil {
		t.Fatal(err)
	}
	ctx, body := context.Background(), []byte("sealed <bytes> & more")
	sum := sha256.Sum256(body)
	must := func(what string, err error) {
		t.Helper()
		if err != nil {
			t.Fatalf("%s: %v", what, err)
		}
	}
	// As the app sends and gets a file.
	put, headers, err := s.PresignPut("pending/a b", int64(len(body)), sum[:], time.Minute)
	must("presign put", err)
	send := func(data []byte) int {
		req, err := http.NewRequest(http.MethodPut, put, bytes.NewReader(data))
		must("request", err)
		req.Header.Set("x-amz-checksum-sha256", headers["x-amz-checksum-sha256"])
		answer, err := http.DefaultClient.Do(req)
		must("put", err)
		answer.Body.Close()
		return answer.StatusCode
	}
	if code := send([]byte("another file")); code != 400 {
		t.Fatalf("a body with another checksum: %d", code)
	}
	if code := send(body); code != 200 {
		t.Fatalf("put: %d", code)
	}
	// As the server looks at it and moves it.
	info, err := s.Head(ctx, "pending/a b")
	must("head", err)
	if info.Size != int64(len(body)) || !bytes.Equal(info.SHA256, sum[:]) || info.LastModified.IsZero() {
		t.Fatalf("head: %+v", info)
	}
	must("copy", s.Copy(ctx, "pending/a b", "final/a"))
	must("delete", s.Delete(ctx, "pending/a b"))
	if _, err := s.Head(ctx, "pending/a b"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("a deleted file: %v", err)
	}
	if err := s.Copy(ctx, "pending/a b", "final/b"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("a copy of nothing: %v", err)
	}
	must("put", s.Put(ctx, "list/x", []byte("{}")))
	if data, err := s.Get(ctx, "list/x"); err != nil || string(data) != "{}" {
		t.Fatalf("get: %q %v", data, err)
	}
	found, err := s.List(ctx, "final/")
	must("list", err)
	if len(found) != 1 || found[0].Key != "final/a" || found[0].Size != int64(len(body)) {
		t.Fatalf("list: %+v", found)
	}
	get, err := s.PresignGet("final/a", time.Minute)
	must("presign get", err)
	answer, err := http.Get(get)
	must("get", err)
	data, _ := io.ReadAll(answer.Body)
	answer.Body.Close()
	if answer.StatusCode != 200 || !bytes.Equal(data, body) {
		t.Fatalf("download: %d %q", answer.StatusCode, data)
	}
}
