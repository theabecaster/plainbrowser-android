// Android's (tools/ios-overlay/server/). Copied into a private copy of the pinned server, never into the iOS repo.
package countdowns

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"plainbrowser.com/server/internal/ids"
)

func TestPlainContractCountdowns(t *testing.T) {
	var f struct {
		Limits struct {
			Min    int `json:"min_s"`
			Max    int `json:"max_s"`
			Extend int `json:"extend_s"`
			Most   int `json:"max_extensions"`
		}
		Keys []struct {
			Conversation, Sender, Key string
			ClientID                  string `json:"client_id"`
		}
	}
	raw, err := os.ReadFile(filepath.Join(os.Getenv("PLAIN_CONTRACT"), "messages", "countdown-model.json"))
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	if f.Limits.Min != MinDuration || f.Limits.Max != MaxDuration || f.Limits.Extend != ExtendStep || f.Limits.Most != MaxExtensions {
		t.Errorf("other limits: %+v", f.Limits)
	}
	if len(f.Keys) < 4 {
		t.Fatalf("%d keys", len(f.Keys))
	}
	parse := func(s string) ids.ID {
		id, err := ids.Parse(s)
		if err != nil {
			t.Fatal(err)
		}
		return id
	}
	for _, c := range f.Keys {
		if got := Key(parse(c.Conversation), parse(c.Sender), parse(c.ClientID)); got != c.Key {
			t.Errorf("another key for %s: %s", c.ClientID, got)
		}
	}
}
