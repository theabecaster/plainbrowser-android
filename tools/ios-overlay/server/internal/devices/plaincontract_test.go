// Android's (tools/ios-overlay/server/). Copied into a private copy of the pinned server, never into the iOS repo.
package devices

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"

	"plainbrowser.com/server/internal/httpx"
)

// text-rules.json, text_limits: what the server's check of a reported body says to a text at the limit. `is` is the pinned Swift's
// verdict; where the server's is another one, the file says so in `server_accepts`.
func TestPlainContractTextLimits(t *testing.T) {
	raw, err := os.ReadFile(filepath.Join(os.Getenv("PLAIN_CONTRACT"), "messages/text-rules.json"))
	if err != nil {
		t.Fatal(err)
	}
	var f struct {
		Limits []struct {
			Name   string `json:"name"`
			Of     string `json:"of"`
			Count  int    `json:"count"`
			Then   string `json:"then"`
			Is     string `json:"is"`
			Server *bool  `json:"server_accepts"`
		} `json:"text_limits"`
	}
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	if len(f.Limits) < 20 {
		t.Fatalf("only %d cases", len(f.Limits))
	}
	text := func(points string) string {
		var b strings.Builder
		for _, p := range strings.Fields(points) {
			n, err := strconv.ParseInt(p, 16, 32)
			if err != nil {
				t.Fatal(err)
			}
			b.WriteRune(rune(n))
		}
		return b.String()
	}
	for _, c := range f.Limits {
		phone := c.Is == "accepted"
		want := phone
		if c.Server != nil {
			if *c.Server == phone {
				t.Errorf("%s: marked as different, and it is not", c.Name)
			}
			want = *c.Server
		}
		data, err := json.Marshal(map[string]string{"t": "text", "text": strings.Repeat(text(c.Of), c.Count) + text(c.Then)})
		if err != nil {
			t.Fatal(err)
		}
		var body map[string]any
		if err := httpx.DecodeJSON(data, &body); err != nil {
			t.Fatalf("%s: %v", c.Name, err)
		}
		if got := validBody(body); got != want {
			t.Errorf("%s: the server accepts: %v, the phone: %v", c.Name, got, phone)
		}
	}
}
