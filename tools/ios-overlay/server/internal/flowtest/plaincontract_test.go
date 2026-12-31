// Android's (tools/ios-overlay/server/). Copied into a private copy of the pinned server, never into the iOS repo.
package flowtest_test

import (
	"bytes"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// messages/auth/account-resolution.json: which account a sign-in opens, by the pinned server with a database. Only the email and Apple
// rows: the pin has neither Google nor restore keys.
func TestPlainContractAccountResolution(t *testing.T) {
	type answer struct {
		Method string `json:"method"`
		Path   string `json:"path"`
		Status int    `json:"status"`
		Error  string `json:"error"`
		State  string `json:"state,omitempty"`
	}
	type row struct {
		Case        string   `json:"case"`
		SignIn      string   `json:"sign_in"`
		AllowCreate *bool    `json:"allow_create"`
		InviteGate  bool     `json:"invite_gate"`
		Status      int      `json:"status"`
		Error       string   `json:"error"`
		Ticket      bool     `json:"signup_ticket"`
		Opens       string   `json:"opens"`
		Made        int      `json:"accounts_made"`
		Then        []answer `json:"then"`
	}
	yes, no := true, false
	const mail, other = "ana@example.com", "ben@example.com"
	var rows []row

	for _, c := range []struct {
		name, method, who string
		allow             *bool
		gate, banned      bool
	}{
		{"known", "email", mail, nil, false, false},
		{"known", "email", mail, &yes, false, false},
		{"known", "email", mail, &no, false, false},
		{"known, typed in capitals and with spaces", "email", "  ANA@Example.com ", &no, false, false},
		{"known, while an invite is needed", "email", mail, nil, true, false},
		{"unknown", "email", other, nil, false, false},
		{"unknown", "email", other, &yes, false, false},
		{"unknown", "email", other, &no, false, false},
		{"unknown, while an invite is needed", "email", other, nil, true, false},
		{"known", "apple", subA, nil, false, false},
		{"known", "apple", subA, &yes, false, false},
		{"known", "apple", subA, &no, false, false},
		{"known, while an invite is needed", "apple", subA, nil, true, false},
		{"unknown", "apple", subB, nil, false, false},
		{"unknown", "apple", subB, &yes, false, false},
		{"unknown", "apple", subB, &no, false, false},
		{"unknown, while an invite is needed", "apple", subB, nil, true, false},
		{"unknown, no account wanted, while an invite is needed", "apple", subB, &no, true, false},
		{"known and banned", "email", mail, nil, false, true},
		{"known and banned", "email", mail, &no, false, true},
		{"known and banned", "apple", subA, nil, false, true},
		{"known and banned", "apple", subA, &no, false, true},
	} {
		e := newEnv(t)
		e.gateOff()
		// Two accounts that share nothing: one made by email, one made with Apple.
		byEmail := e.accountID(e.emailSignIn(mail, 201))
		appleToken, _ := e.appleSignIn(subA)
		byApple := e.accountID(appleToken)
		if byEmail == byApple {
			t.Fatal("two methods made one account")
		}
		if c.banned {
			e.exec(`UPDATE accounts SET banned_at = now(), ban_rule = 3, auth_version = auth_version + 1`)
		}
		if c.gate {
			e.gateOn()
		}
		e.clock.Advance(31 * time.Second)
		before := e.count(`SELECT count(*) FROM accounts`)

		var body map[string]any
		path := "/v1/auth/apple"
		if c.method == "email" {
			path = "/v1/auth/email/finish"
			e.want(e.call("POST", "/v1/auth/email/start", "", map[string]any{"email": c.who}), 204, "")
			sent := e.mail.Sent()
			body = map[string]any{"email": c.who, "code": e.lastCode(sent[len(sent)-1].To)}
		} else {
			body = e.appleBody("sign_in", c.who, "", nil)
		}
		if c.allow != nil {
			body["allow_create"] = *c.allow
		}
		r := e.call("POST", path, "", body)
		out := row{Case: c.name, SignIn: c.method, AllowCreate: c.allow, InviteGate: c.gate, Status: r.Status, Error: r.code(),
			Ticket: r.str("signup_ticket") != "", Opens: "none", Made: e.count(`SELECT count(*) FROM accounts`) - before, Then: []answer{}}
		if token := r.str("session_token"); token != "" {
			switch e.accountID(token) {
			case byEmail:
				out.Opens = "the account made by email"
			case byApple:
				out.Opens = "the account made with Apple"
			default:
				out.Opens = "a new account"
			}
			if c.banned {
				look := func(method, path string, body any) {
					a := e.call(method, path, token, body)
					state := ""
					if path == "/v1/account/status" {
						state = a.str("state")
					}
					out.Then = append(out.Then, answer{method, path, a.Status, a.code(), state})
				}
				look("GET", "/v1/account", nil)
				look("GET", "/v1/account/status", nil)
				look("GET", "/v1/auth/methods", nil)
				look("PUT", "/v1/account/handle", map[string]any{"handle": "other"})
				if c.method == "apple" {
					e.appleReauth(c.who, token)
				} else {
					e.clock.Advance(31 * time.Second)
					e.want(e.call("POST", "/v1/auth/email/start", token, map[string]any{"purpose": "reauth"}), 204, "")
					e.want(e.call("POST", "/v1/auth/email/finish", token, map[string]any{"purpose": "reauth", "code": e.lastCode(mail)}), 204, "")
				}
				look("POST", "/v1/account/delete", map[string]any{})
			}
		}
		rows = append(rows, out)
	}
	writeContract(t, "messages/auth/account-resolution.json", map[string]any{
		"_note": "Which account a sign-in opens (plan 04 D1, cases 1 to 3 and 7), by the pinned Go server with a database. Before each case there are two accounts: one made by email, one made with Apple. allow_create null: the request leaves it out. then: what a banned account's new session may do; the delete comes after a reauth with the same method. The pin has no Google and no restore key (cases 5 and 6, G1 to G9). Case 4 is decided on the phone.",
		"cases": rows,
	})
}

func writeContract(t *testing.T, name string, value any) {
	t.Helper()
	folder := os.Getenv("PLAIN_CONTRACT_OUT")
	if folder == "" {
		t.Fatal("PLAIN_CONTRACT_OUT is not set")
	}
	var text bytes.Buffer
	w := json.NewEncoder(&text)
	w.SetEscapeHTML(false)
	w.SetIndent("", " ")
	if err := w.Encode(value); err != nil {
		t.Fatal(err)
	}
	place := filepath.Join(folder, name)
	if err := os.MkdirAll(filepath.Dir(place), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(place, text.Bytes(), 0o644); err != nil {
		t.Fatal(err)
	}
}

// messages/join/join-routes.json: the relay of Use Another Device, asked and answered by the pinned server with a database. The ids and
// the sealed bytes are ours and fixed: the server never opens them.
func TestPlainContractJoinRoutes(t *testing.T) {
	type event struct {
		Name string         `json:"name"`
		Data map[string]any `json:"data"`
	}
	type step struct {
		Wait   int            `json:"wait_s,omitempty"`
		Who    string         `json:"who"`
		Method string         `json:"method"`
		Path   string         `json:"path"`
		Body   any            `json:"body"`
		Times  int            `json:"times,omitempty"`
		Status int            `json:"status"`
		Answer map[string]any `json:"answer"`
		Hears  []event        `json:"old_phone_hears,omitempty"`
	}
	type script struct {
		Case  string `json:"case"`
		Steps []step `json:"steps"`
	}
	const mail, new_, old = "ana@example.com", "new phone", "old phone"
	fixed := func(n int, seed byte) string {
		b := make([]byte, n)
		for i := range b {
			b[i] = seed + byte(i)
		}
		return b64u(b)
	}
	code := func(seed byte, kind int) map[string]any {
		return map[string]any{"join_id": fixed(16, seed), "kind": kind, "commit": fixed(32, seed)}
	}
	sealed := func(seed byte) map[string]any { return map[string]any{"enc": fixed(32, seed), "blob": fixed(88, seed)} }
	const joins, status, live, blob = "/v1/account/joins", "/v1/account/joins/status", "/v1/account/joins/live", "/v1/account/joins/mine/blob"
	of := func(seed byte) string { return joins + "/" + fixed(16, seed) }

	var scripts []script
	run := func(name string, does func(e *env, ana *person, tokens map[string]string, ask func(step, ...string))) {
		e := newDeviceEnv(t)
		ana, d1 := e.emailPerson(mail, "ana")
		tokens := map[string]string{old: d1.token, new_: e.freshSignIn(mail)}
		stream := e.open(d1.token, 0, false)
		stream.want("meta")
		out := script{Case: name}
		does(e, ana, tokens, func(s step, hears ...string) {
			if s.Wait > 0 {
				e.clock.Advance(time.Duration(s.Wait) * time.Second)
			}
			var r resp
			for i := 0; i < max(1, s.Times); i++ {
				r = e.call(s.Method, s.Path, tokens[s.Who], s.Body)
			}
			s.Status, s.Answer = r.Status, r.Body
			for _, name := range hears {
				s.Hears = append(s.Hears, event{name, stream.want(name).json(t)})
			}
			out.Steps = append(out.Steps, s)
		})
		scripts = append(scripts, out)
	}
	get := func(who, path string) step { return step{Who: who, Method: "GET", Path: path} }
	post := func(seed byte, kind int) step {
		return step{Who: new_, Method: "POST", Path: joins, Body: code(seed, kind)}
	}
	put := func(who string, id, seed byte) step {
		return step{Who: who, Method: "PUT", Path: of(id), Body: sealed(seed)}
	}
	end := func(who string, id byte, reason string) step {
		return step{Who: who, Method: "DELETE", Path: of(id) + "?reason=" + reason}
	}
	after := func(seconds int, s step) step { s.Wait = seconds; return s }
	times := func(n int, s step) step { s.Times = n; return s }

	run("a code, its answer, and the answer read twice", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		ask(get(new_, status))
		ask(step{Who: old, Method: "PUT", Path: "/v1/devices/me/joins"})
		ask(get(new_, status))
		ask(get(old, live))
		ask(post(1, 1), "join")
		ask(get(new_, blob))
		ask(get(old, live))
		ask(get(old, of(1)))
		ask(put(old, 1, 100), "join_ended")
		ask(put(old, 1, 150))
		ask(get(old, live))
		ask(get(old, of(1)))
		ask(get(new_, blob))
		ask(get(new_, blob))
	})
	run("a tablet's code", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		ask(post(1, 2), "join")
		ask(get(old, live))
		ask(get(old, of(1)))
	})
	run("a code that is taken back", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		ask(post(1, 1), "join")
		ask(end(new_, 1, "bogus"))
		ask(end(new_, 1, "cancelled"), "join_ended")
		ask(end(new_, 1, "cancelled"))
		ask(put(old, 1, 100))
		ask(post(2, 1), "join")
		ask(end(new_, 2, "failed"), "join_ended")
	})
	run("a third code ends the first", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		ask(post(1, 1), "join")
		ask(after(1, post(2, 1)), "join")
		ask(after(1, get(old, live)))
		ask(after(1, post(3, 1)), "join_ended", "join")
		ask(get(old, live))
	})
	run("the code before the one on screen is answered", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		ask(post(1, 1), "join")
		ask(after(570, post(2, 1)), "join")
		ask(put(old, 1, 100), "join_ended")
		ask(get(new_, blob))
		ask(after(31, get(new_, blob)))
	})
	run("ten minutes", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		ask(post(1, 1), "join")
		ask(after(599, get(old, live)))
		ask(get(old, of(1)))
		ask(after(1, get(old, live)))
		ask(get(old, of(1)))
		ask(put(old, 1, 100))
	})
	run("who may ask", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		_, ben := e.emailPerson("ben@example.com", "ben")
		tokens["another account's phone"], tokens["another sign-in"], tokens["nobody"] = ben.token, e.freshSignIn(mail), ""
		ask(post(1, 1), "join")
		wrong := post(2, 1)
		wrong.Who = old
		ask(wrong)
		ask(get(old, status))
		ask(get(old, blob))
		ask(end(old, 1, "cancelled"))
		ask(get(new_, live))
		ask(get(new_, of(1)))
		ask(put(new_, 1, 100))
		ask(get("another account's phone", live))
		ask(get("another account's phone", of(1)))
		ask(put("another account's phone", 1, 100))
		ask(end("another sign-in", 1, "cancelled"))
		ask(get(old, live))
		ask(put(old, 1, 100), "join_ended")
		ask(get("another sign-in", blob))
		ask(get("nobody", status))
	})
	run("what is not in its form", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		ask(step{Who: new_, Method: "POST", Path: joins, Body: map[string]any{"join_id": fixed(15, 1), "kind": 1, "commit": fixed(32, 1)}})
		ask(step{Who: new_, Method: "POST", Path: joins, Body: map[string]any{"join_id": fixed(16, 1), "kind": 1, "commit": fixed(31, 1)}})
		ask(post(1, 0))
		ask(post(1, 3))
		ask(post(1, 1), "join")
		ask(post(1, 1))
		for _, size := range [][2]int{{31, 88}, {33, 88}, {32, 15}, {32, 513}} {
			ask(step{Who: old, Method: "PUT", Path: of(1), Body: map[string]any{"enc": fixed(size[0], 1), "blob": fixed(size[1], 1)}})
		}
		ask(get(old, joins+"/short"))
		ask(step{Who: new_, Method: "DELETE", Path: joins + "/short?reason=cancelled"})
		ask(step{Who: new_, Method: "DELETE", Path: of(1)})
	})
	run("the sign-in that shows the code ends", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		ask(post(1, 1), "join")
		ask(step{Who: new_, Method: "POST", Path: "/v1/auth/sign-out"}, "join_ended")
		ask(get(new_, blob))
		ask(put(old, 1, 100))
	})
	run("the old phone signed out", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		e.want(e.call("POST", "/v1/auth/sign-out", tokens[old], map[string]any{}), 204, "")
		ask(get(new_, status))
	})
	run("a review account", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		e.exec(`UPDATE email_identities SET review = true WHERE account_id = $1`, ana.account)
		ask(get(new_, status))
		ask(post(1, 1))
	})
	run("five phones already", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		for i := 0; i < 4; i++ {
			d, r := ana.enrollWith(e.freshSignIn(mail), true)
			e.want(r, 200, "")
			tokens["the fifth phone"] = d.token
		}
		tokens[new_] = e.freshSignIn(mail)
		ask(post(1, 1))
		ask(get("the fifth phone", of(1)))
	})
	run("too often", func(e *env, ana *person, tokens map[string]string, ask func(step, ...string)) {
		e.limitsOn()
		ask(times(40, get(new_, blob)))
		ask(get(new_, blob))
		for i := byte(0); i < 20; i++ {
			e.want(e.call("POST", joins, tokens[new_], code(i, 1)), 201, "")
		}
		ask(post(50, 1))
	})
	writeContract(t, "messages/join/join-routes.json", map[string]any{
		"_note":   "The relay of Use Another Device: what the pinned Go server with a database answers, step by step (joins.go). new phone: a sign-in with no device yet; old phone: a device in the list. wait_s: the clock goes on before the step. times: asked so often, the last answer stands. answer null: no body. old_phone_hears: the events of its open stream. In an error only error and retry_after_s count; message is for people who read logs. Ids and sealed bytes are made up; device-join.json has real ones.",
		"scripts": scripts,
	})
}
