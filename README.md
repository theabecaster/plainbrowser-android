# Plain for Android

A fast, calm web browser for Android, made first for foldables and working on every phone and tablet.

This is the Android twin of [Plain for iPhone](https://github.com/theabecaster/plainbrowser): the same
features, the same quiet controls and the same smooth feel, built natively for Android. People on Android
and on iPhone will use Messages, Site Comments, friends and People Nearby together.

## Status

**In the making. There is no app to install yet:** nothing is on Google Play, and no finished build is offered here.
Much of the foundation is built and tested (tabs and windows, storage, the web page itself, content blocking,
the bytes of Messages); most screens are not. What Plain does is described in the
[iPhone repo](https://github.com/theabecaster/plainbrowser), and Android is to have all of it that the system allows.

## For readers of the code

- Kotlin, Android Views for the parts that move under the finger, Compose for the quieter screens, the phone's own WebView for pages.
- [docs/architecture.md](docs/architecture.md): the modules and who owns what.
- [docs/decisions.md](docs/decisions.md): what was chosen and why.
- [docs/development.md](docs/development.md): how to build it and what a computer needs.
- [docs/testing.md](docs/testing.md) and [docs/porting.md](docs/porting.md): how Android is held to the iPhone app, by test cases that both run.

Comments mention "plan 01, 2.3" and the like. The plan is a working paper of the maintainers and is not published;
[docs/architecture.md](docs/architecture.md), "The plan", explains the marks.

## Feedback

Found a problem or have an idea? Open an issue here on GitHub. For Plain on the iPhone, use the
[iPhone repo's issues](https://github.com/theabecaster/plainbrowser/issues).

## License

[GNU Affero General Public License v3.0 only](LICENSE). Parts by others keep their own licences, named in
[docs/decisions.md](docs/decisions.md) and beside the files.
