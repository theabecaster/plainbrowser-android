// Android's (tools/ios-overlay/server/). Copied into a private copy of the pinned server, never into the iOS repo.
package protocol

import (
	"crypto/ed25519"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"

	"plainbrowser.com/server/internal/ids"
)

// contract reads a file that the pinned Swift wrote.
func contract(t *testing.T, name string, into any) {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join(os.Getenv("PLAIN_CONTRACT"), "messages", name))
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(raw, into); err != nil {
		t.Fatal(err)
	}
}

func unhex(t *testing.T, s string) []byte {
	t.Helper()
	b, err := hex.DecodeString(s)
	if err != nil {
		t.Fatal(err)
	}
	return b
}

func key32(t *testing.T, s string) (k [32]byte) {
	t.Helper()
	b := unhex(t, s)
	if len(b) != 32 {
		t.Fatalf("%d bytes, not 32", len(b))
	}
	copy(k[:], b)
	return k
}

func anID(t *testing.T, s string) (id ids.ID) {
	t.Helper()
	b := unhex(t, strings.ReplaceAll(s, "-", ""))
	if len(b) != 16 {
		t.Fatalf("%d bytes, not 16", len(b))
	}
	copy(id[:], b)
	return id
}

func some(t *testing.T, n, least int) {
	t.Helper()
	if n < least {
		t.Fatalf("%d cases, expected %d or more", n, least)
	}
}

func TestPlainContractSignatures(t *testing.T) {
	var f struct {
		Cases []struct {
			Name, Message, Signature string
			PublicKey                string `json:"public_key"`
			Good                     bool
		}
	}
	contract(t, "signatures.json", &f)
	some(t, len(f.Cases), 35)
	// The two libraries do not read every unusual input alike. The number of such cases is fixed, and in each of them the phone is the
	// stricter one.
	apart := 0
	for _, c := range f.Cases {
		got := ed25519.Verify(unhex(t, c.PublicKey), unhex(t, c.Message), unhex(t, c.Signature))
		if got != c.Good {
			apart++
		}
		if c.Good && !got {
			t.Errorf("%s: iOS takes it, Go does not", c.Name)
		}
	}
	if apart != 6 {
		t.Errorf("the two libraries differ in %d cases, not in 6", apart)
	}
}

func TestPlainContractBundleHash(t *testing.T) {
	var f struct {
		Cases []struct {
			Name              string
			ClientID          string  `json:"client_id"`
			Conversation      string  `json:"conversation_id"`
			MembershipVersion uint64  `json:"membership_version"`
			MembershipHash    string  `json:"membership_hash"`
			RetractSeq        *uint64 `json:"retract_seq"`
			Excluded          []string
			Envelopes         []string
			Hash              *string
		}
	}
	contract(t, "bundle-hash.json", &f)
	some(t, len(f.Cases), 15)
	for _, c := range f.Cases {
		b := Bundle{ClientID: anID(t, c.ClientID), Conversation: anID(t, c.Conversation), MembershipVersion: c.MembershipVersion, MembershipHash: key32(t, c.MembershipHash)}
		if c.RetractSeq != nil {
			b.RetractSeq = *c.RetractSeq
		}
		for _, e := range c.Excluded {
			b.Excluded = append(b.Excluded, anID(t, e))
		}
		for _, line := range c.Envelopes {
			p := strings.Fields(line)
			class, _ := strconv.ParseUint(p[2], 10, 8)
			notify, _ := strconv.ParseUint(p[3], 10, 8)
			b.Envelopes = append(b.Envelopes, Envelope{Device: anID(t, p[0]), Prekey: anID(t, p[1]), Class: uint8(class), Notify: uint8(notify), Enc: key32(t, p[4]), CT: unhex(t, p[5])})
		}
		// The two counts are checked by the server's handlers, before this package.
		good := b.Canonical() && len(b.Envelopes) <= MaxEnvelopes && len(b.Excluded) <= 255
		if c.Hash == nil {
			if good && len(b.Envelopes) > 0 {
				t.Errorf("%s: iOS refuses it, Go does not", c.Name)
			}
			continue
		}
		if got := b.Hash(); !good || hex.EncodeToString(got[:]) != *c.Hash {
			t.Errorf("%s: another hash (canonical: %v)", c.Name, good)
		}
	}
}

func TestPlainContractDeviceLists(t *testing.T) {
	var f struct {
		Lists   map[string]struct{ DL, Sig, List_Hash string }
		Refused []struct{ Name, DL string }
	}
	contract(t, "device-list-cases.json", &f)
	some(t, len(f.Lists), 22)
	some(t, len(f.Refused), 11)
	for name, c := range f.Lists {
		dl, sig := unhex(t, c.DL), unhex(t, c.Sig)
		l, err := ParseDeviceList(dl)
		if err != nil {
			t.Errorf("%s: Go refuses it", name)
			continue
		}
		if hash := ListHash(dl, sig); hex.EncodeToString(hash[:]) != c.List_Hash || hex.EncodeToString(l.Encode()) != c.DL {
			t.Errorf("%s: another hash, or other bytes when written again", name)
		}
		if VerifyDeviceList(l, dl, sig) == strings.Contains(name, "wrong signature") {
			t.Errorf("%s: its signature is judged another way", name)
		}
	}
	for _, c := range f.Refused {
		if _, err := ParseDeviceList(unhex(t, c.DL)); err == nil {
			t.Errorf("%s: iOS refuses it, Go does not", c.Name)
		}
	}
}

func TestPlainContractPrekeys(t *testing.T) {
	var f struct {
		DeviceKey string `json:"device_key"`
		Prekeys   map[string]struct{ PK, Sig, Prekey_ID string }
		Refused   []struct{ Name, PK string }
	}
	contract(t, "prekey-cases.json", &f)
	some(t, len(f.Prekeys), 7)
	some(t, len(f.Refused), 5)
	verified := 0
	for name, c := range f.Prekeys {
		pk := unhex(t, c.PK)
		p, err := ParsePrekey(pk)
		if err != nil {
			t.Errorf("%s: Go refuses it", name)
			continue
		}
		if id := p.ID(); hex.EncodeToString(id[:]) != c.Prekey_ID || hex.EncodeToString(p.Encode()) != c.PK {
			t.Errorf("%s: another id, or other bytes when written again", name)
		}
		if VerifyPrekey(key32(t, f.DeviceKey), pk, unhex(t, c.Sig)) {
			verified++
		}
	}
	if verified == 0 {
		t.Error("Go verifies none of the signatures")
	}
	for _, c := range f.Refused {
		if _, err := ParsePrekey(unhex(t, c.PK)); err == nil {
			t.Errorf("%s: iOS refuses it, Go does not", c.Name)
		}
	}
}

func TestPlainContractCommits(t *testing.T) {
	var f struct {
		DeviceKeys map[string]string `json:"device_keys"`
		People     map[string]string
		Commits    map[string]struct {
			C, Sig, Hash string
		}
		Rules []struct {
			Commit string
			After  *string
			Is     bool
		}
	}
	contract(t, "membership-cases.json", &f)
	some(t, len(f.Commits), 36)
	some(t, len(f.Rules), 33)
	parsed := map[string]*Commit{}
	verified := 0
	for name, c := range f.Commits {
		raw, sig := unhex(t, c.C), unhex(t, c.Sig)
		k, err := ParseCommit(raw)
		if err != nil {
			t.Errorf("%s: Go refuses it", name)
			continue
		}
		parsed[name] = k
		if hash := CommitHash(raw, sig); hex.EncodeToString(hash[:]) != c.Hash || hex.EncodeToString(k.Encode()) != c.C {
			t.Errorf("%s: another hash, or other bytes when written again", name)
		}
		for person, id := range f.People {
			if device, has := f.DeviceKeys[person]; has && anID(t, id) == k.ActorAccount && VerifyCommit(key32(t, device), raw, sig) {
				verified++
			}
		}
	}
	some(t, verified, 20)
	for _, r := range f.Rules {
		k := parsed[r.Commit]
		if k == nil {
			continue
		}
		var old []Member
		var kind uint8
		chained := true
		if r.After != nil {
			before := parsed[*r.After]
			old, kind = before.Members, before.Kind
			if old == nil {
				old = []Member{}
			}
			// What CheckCommit leaves to its caller.
			hash := CommitHash(unhex(t, f.Commits[*r.After].C), unhex(t, f.Commits[*r.After].Sig))
			chained = k.PredHash == hash && k.PredVersion == before.NewVersion && k.Conversation == before.Conversation
		}
		if got := chained && CheckCommit(k, old, kind) == nil; got != r.Is {
			t.Errorf("%s: Go says %v, iOS %v", r.Commit, got, r.Is)
		}
	}
}

func TestPlainContractIDs(t *testing.T) {
	var f struct {
		DMs []struct{ A, B, Conversation string } `json:"dm_ids"`
	}
	contract(t, "ids-more.json", &f)
	some(t, len(f.DMs), 12)
	for _, c := range f.DMs {
		if got := DMConversationID(anID(t, c.A), anID(t, c.B)); hex.EncodeToString(got[:]) != c.Conversation {
			t.Errorf("another conversation for %s and %s", c.A, c.B)
		}
	}
}

func TestPlainContractLengths(t *testing.T) {
	var f struct {
		Lengths []struct {
			Length int
			Legal  bool
		} `json:"ciphertext_lengths"`
	}
	contract(t, "padding.json", &f)
	some(t, len(f.Lengths), 19)
	for _, c := range f.Lengths {
		// iOS's list holds the resend's length too.
		if got := LegalCT(c.Length, true); got != c.Legal {
			t.Errorf("%d: Go says %v, iOS %v", c.Length, got, c.Legal)
		}
	}
}
