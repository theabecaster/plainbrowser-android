// Android's (tools/ios-overlay/server/). Copied into a private copy of the pinned server, never into the iOS repo.
package httpx

import (
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

// strict-json.json: the verdict of the server's own reader on every case. `value` and `only_integers` are the pinned Swift's; where the
// server's verdict is another one, the file says so in `server_accepts`, and that must be what this reader does.
func TestPlainContractStrictJSON(t *testing.T) {
	raw, err := os.ReadFile(filepath.Join(os.Getenv("PLAIN_CONTRACT"), "messages/strict-json.json"))
	if err != nil {
		t.Fatal(err)
	}
	var f struct {
		Cases []struct {
			Name         string `json:"name"`
			Bytes        string `json:"bytes"`
			OnlyIntegers bool   `json:"only_integers"`
			Server       *bool  `json:"server_accepts"`
		} `json:"cases"`
		Scores []struct {
			JSON  string `json:"json"`
			Plain bool   `json:"accepted_without_the_exception"`
		} `json:"relevance_score"`
	}
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	if len(f.Cases) < 90 || len(f.Scores) < 10 {
		t.Fatalf("only %d cases and %d scores", len(f.Cases), len(f.Scores))
	}
	// The exception itself is the phone's alone: the server writes a push and reads none.
	for _, c := range f.Scores {
		if got := CheckJSON([]byte(c.JSON)) == nil; got != c.Plain {
			t.Errorf("%s: the server accepts: %v, the phone: %v", c.JSON, got, c.Plain)
		}
	}
	for _, c := range f.Cases {
		data, err := hex.DecodeString(c.Bytes)
		if err != nil {
			t.Fatal(err)
		}
		want := c.OnlyIntegers
		if c.Server != nil {
			if *c.Server == c.OnlyIntegers {
				t.Errorf("%s: marked as different, and it is not", c.Name)
			}
			want = *c.Server
		}
		if got := CheckJSON(data) == nil; got != want {
			t.Errorf("%s: the server accepts: %v, the phone: %v", c.Name, got, c.OnlyIntegers)
		}
		var v any
		if got := DecodeJSON(data, &v) == nil; got != want {
			t.Errorf("%s: the server decodes: %v, the phone accepts: %v", c.Name, got, c.OnlyIntegers)
		}
	}
}
