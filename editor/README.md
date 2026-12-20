# XaliCrates Web Editor

Zero-build static web editor for XaliCrates `crates/<id>.yml` and `animations/<id>.yml` files, hosted at **[crate.xali.to](https://crate.xali.to)**. Form fields, limits, defaults, and inline tips are generated from Kotlin models (`web/schema.json`), sharing its renderer and encrypted relay engine with XaliMenu via [`xali-web/editor`](https://github.com/Xalitoria/xali-web/tree/main/editor).

For server setup, `/xalicrates web`, `/xalicrates share`, and direct HTTP (`editor.port: 8124`), see **[Web Editor and Migration](../wiki/Web-Editor-and-Migration.md)** ([Xalitoria Wiki](https://wiki.xalitoria.com/xali-crates/web-editor-and-migration/)).

## YAML Subset (`web/src/yaml.js`)

Fail-closed, dependency-free YAML parser/writer tailored to XaliCrates configs:

- **Supported:** nested maps/lists, single-line `[]`/`{}`, block scalars (`|`, `>` with `-`/`+`), quotes, numbers, booleans, nulls, `---`/`...`, and `#` comments.
- **Rejected intentionally:** tab indentation, duplicate keys, prototype keys (`__proto__`), anchors/aliases/tags, multi-line `[]`/`{}`, inline nested lists (`- - 1`), and integers outside `±(2^53 - 1)` (quote those).

## Development

```console
user $ ./gradlew :crates:editor:schema :crates:editor:test   # regenerate & verify web/schema.json
user $ node --test crates/editor/web/test/                   # run web editor tests
```

Do not edit `web/src/shared/` directly — edit `web/editor/` and run `scripts/xali sync --web`.

## See Also

- [XaliCrates](../README.md) · [Web Editor and Migration](../wiki/Web-Editor-and-Migration.md)
- [XaliMenu editor](https://github.com/Xalitoria/xali-menu/blob/main/editor/README.md) · [Shared relay](https://github.com/Xalitoria/xali-web/tree/main/relay) · [Shared web editor engine](https://github.com/Xalitoria/xali-web/tree/main/editor)

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`../LICENSE`](../LICENSE). Bundled third-party files in `web/src/shared/vendor/` keep their own licenses — see [`web/src/shared/vendor/README.md`](web/src/shared/vendor/README.md).
