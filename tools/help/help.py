#!/usr/bin/env python3
"""The help that the Android app ships, made from the iPhone app's (docs/plan/01, 2.6; docs/development.md, "Words").

    help.py make [<root>]                 write :ui:feature:sheets' help.json, from contract/help/help.json and tools/help/android-overrides.json
    help.py check [--complete] [<root>]   the file is what make writes, and every override still fits its iOS article
    help.py show <article id>             the iOS article and the fingerprint that its override carries

An article ships only when android-overrides.json says that somebody read it for Android. --complete also fails on one that nobody read,
and on words that wait for the owner: for a release.
"""
import hashlib
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "strings"))
from strings import APPLE, WAITS, Fault, Faults, fault_list, read_json  # noqa: E402

IOS = "contract/help/help.json"
OVERRIDES = "tools/help/android-overrides.json"
OUTPUT = "ui/feature/sheets/src/main/res/raw/help.json"
LANGUAGES = ("en", "es")
TEXTS = {"titles", "context", "answer", "body"}         # what a person reads
LISTS = {"keys", "asks"}                                # what a person types: an iPhone may be named there
FIELDS = {"id", "title", "place", "kind", "since", "changed"} | TEXTS | LISTS
DROPPED = {"title", "since", "changed"}                 # title is titles.en again; the others count iOS builds


def fingerprint(value):
    return hashlib.sha256(json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()).hexdigest()[:16]


def words_fault(field, value):
    """What is wrong with a field written for Android, or None."""
    if field not in TEXTS | LISTS:
        return "%s is no field that Android may write" % field
    if not isinstance(value, dict) or set(value) != set(LANGUAGES):
        return "%s needs both languages" % field
    kind = str if field in TEXTS else list
    if not all(isinstance(one, kind) and one for one in value.values()):
        return "%s is empty, or not in its form" % field
    if field in LISTS and not all(isinstance(one, str) and one.strip() for every in value.values() for one in every):
        return "%s is a list of texts" % field
    return None


def build(root):
    """The file, what is open, what waits for the owner, and the faults."""
    ios, ours = read_json(root / IOS), read_json(root / OVERRIDES)
    if set(ios) != {"build", "articles", "places", "phrases", "lines"}:
        raise Fault(IOS, 0, "its parts are not the ones this script knows")
    if set(ours) != {"articles", "places", "lines"} or set(ours["places"]) != {"not on Android", "Android's own"}:
        raise Fault(OVERRIDES, 0, 'its parts are articles, lines and places ("not on Android", "Android\'s own")')
    faults, waiting, made, open_ones = [], [], [], []
    articles = {}
    for article in ios["articles"]:
        if set(article) - FIELDS or article["id"] in articles:
            raise Fault(IOS, 0, "%s: a field this script does not know, or a second one with this id" % article.get("id"))
        articles[article["id"]] = article

    away, added = ours["places"]["not on Android"], ours["places"]["Android's own"]
    faults += ["places: %s is no place of the iPhone app" % place for place in away if place not in ios["places"]]
    faults += ["places: %s is a place of the iPhone app already" % place for place in added if place in ios["places"]]
    faults += ["places: %s has no reason" % place for place, why in {**away, **added}.items() if not isinstance(why, str) or not why.strip()]
    places = [place for place in ios["places"] if place not in away] + sorted(added)

    faults += ["%s is no article of the iPhone app (any more)" % name for name in ours["articles"] if name not in articles]
    for name, article in articles.items():
        about = ours["articles"].get(name)
        if about is None:
            open_ones.append(name)
            continue
        answers = {"keep", "words", "not on Android"} & set(about)
        if len(answers) != 1 or set(about) - answers - {"ios", "place", "reason", "owner", "Apple's own"}:
            faults.append('%s: say one of "keep": true, "words": {..} or "not on Android": "why"' % name)
            continue
        if about.get("ios") != fingerprint(article):
            faults.append("%s changed on iOS after it was read for Android. Read it again (help.py show %s), then set \"ios\" to %s"
                          % (name, name, fingerprint(article)))
            continue
        if "not on Android" in about:
            if not isinstance(about["not on Android"], str) or not about["not on Android"].strip():
                faults.append("%s: not on Android, and no reason" % name)
            continue
        new = {field: value for field, value in article.items() if field not in DROPPED}
        if "words" in about:
            wrong = [found for found in (words_fault(field, value) for field, value in about["words"].items()) if found]
            if wrong or not about["words"] or not about.get("reason") or not about.get("owner"):
                faults.append("%s: %s" % (name, "; ".join(wrong) or "new words need a reason and an owner"))
                continue
            new.update(about["words"])
            if about["owner"] == WAITS:
                waiting.append(name)
        elif about["keep"] is not True:
            faults.append('%s: "keep" is true or not there' % name)
        if "place" in about:
            new["place"] = about["place"]
        if new.get("place") not in (None, "none", *places):
            faults.append("%s opens %s, which Android does not have" % (name, new["place"]))
        missing = [field for field in sorted(TEXTS & set(new)) if set(new[field]) != set(LANGUAGES)]
        faults += ["%s: %s is not in both languages" % (name, field) for field in missing]
        apple = sorted({word for field in TEXTS & set(new) for text in new[field].values() for word in APPLE.findall(text)})
        if apple and not about.get("Apple's own"):
            faults.append("%s says %s. Write Android's words, or say under \"Apple's own\" why it means the real thing" % (name, ", ".join(apple)))
        made.append(new)

    lines = {language: dict(every) for language, every in ios["lines"].items()}
    for key, about in ours["lines"].items():
        was = {language: ios["lines"][language].get(key) for language in LANGUAGES}
        if not isinstance(about, dict) or set(about) != {"ios", "en", "es", "reason", "owner"} or not all(about.values()):
            faults.append("lines: %s has not exactly these, none empty: en, es, ios, owner, reason" % key)
        elif about["ios"] != was:
            faults.append("lines: %s is not what it was on iOS when Android's text was written: %s" % (key, json.dumps(was, ensure_ascii=False)))
        else:
            for language in LANGUAGES:
                lines[language][key] = about[language]
            if about["owner"] == WAITS:
                waiting.append("the line " + key)
    faults += ["the line %s says %s (%s)" % (key, word, language) for language, every in lines.items() for key, text in every.items()
               for word in APPLE.findall(text)]
    # build 0: the app then keeps every article; iOS's own number counts its builds. What a person types is searched as on iOS.
    whole = {"build": 0, "articles": made, "places": places, "phrases": ios["phrases"], "lines": lines}
    return json.dumps(whole, ensure_ascii=False, separators=(",", ":"), sort_keys=True) + "\n", open_ones, waiting, faults


def make(root):
    text, _, _, faults = build(root)
    fault_list("help", faults)
    (root / OUTPUT).parent.mkdir(parents=True, exist_ok=True)
    (root / OUTPUT).write_text(text, encoding="utf-8")


def check(root, complete=False):
    text, open_ones, waiting, faults = build(root)
    if not (root / OUTPUT).is_file() or (root / OUTPUT).read_text(encoding="utf-8") != text:
        faults.append("%s is not what the generator writes: run tools/help/help.py make" % OUTPUT)
    if complete:
        faults += ["%s: nobody has read this article for Android" % name for name in open_ones]
        faults += ["%s: its words wait for the owner" % name for name in waiting]
    fault_list("help", faults)
    return "help: %d articles in the app. Open: %d not read for Android yet, %d texts wait for the owner" % (
        len(json.loads(text)["articles"]), len(open_ones), len(waiting))


def show(root, name):
    found = [article for article in read_json(root / IOS)["articles"] if article["id"] == name]
    if not found:
        raise Fault(IOS, 0, "no article %s" % name)
    return "%s\nios: %s" % (json.dumps(found[0], ensure_ascii=False, indent=1), fingerprint(found[0]))


def main():
    words = sys.argv[1:]
    complete = "--complete" in words
    rest = [word for word in words if word != "--complete"]
    here = Path(__file__).resolve().parents[2]
    try:
        if rest[:1] == ["make"] and len(rest) < 3 and not complete:
            make(Path(rest[1]) if len(rest) == 2 else here)
        elif rest[:1] == ["check"] and len(rest) < 3:
            print(check(Path(rest[1]) if len(rest) == 2 else here, complete))
        elif rest[:1] == ["show"] and len(rest) == 2 and not complete:
            print(show(here, rest[1]))
        else:
            print(__doc__.strip(), file=sys.stderr)
            return 2
    except (Fault, Faults) as wrong:
        print(wrong, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
