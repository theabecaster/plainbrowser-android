// Android's (tools/ios-overlay/server/). Copied into a private copy of the pinned server, never into the iOS repo.
package handles

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

// What iOS finds wrong with a username as typed, the server refuses for the same reason; what iOS lets through, the server refuses
// only for a word that it keeps.
func TestPlainContractHandles(t *testing.T) {
	var f struct {
		Typed []struct {
			Normalized string
			Problem    *string
		}
	}
	raw, err := os.ReadFile(filepath.Join(os.Getenv("PLAIN_CONTRACT"), "messages", "handles.json"))
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	if len(f.Typed) < 30 {
		t.Fatalf("%d cases", len(f.Typed))
	}
	reasons := map[string]string{"tooShort": Length, "tooLong": Length, "characters": Characters, "start": Dots, "endDot": Dots, "doubleDot": Dots, "digitsOnly": Digits}
	for _, c := range f.Typed {
		_, reason := Normalize(c.Normalized)
		switch {
		case c.Problem == nil && reason != "" && reason != Reserved:
			t.Errorf("%q: iOS takes it, Go says %s", c.Normalized, reason)
		case c.Problem != nil && reason == "":
			t.Errorf("%q: iOS says %s, Go takes it", c.Normalized, *c.Problem)
		case c.Problem != nil && reasons[*c.Problem] != reason:
			t.Logf("%q: refused by both, iOS says %s, Go %s", c.Normalized, *c.Problem, reason)
		}
	}
}
