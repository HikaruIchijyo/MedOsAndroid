# Synthetic desktop protocol vectors

These eleven JSON files were generated from the reviewed Python `sync_records` and `study_highlights` implementations using an in-memory SQLite database. They contain only synthetic highlights and identities. No account database, installed content, credential or medical key was opened. Cursor strings remain opaque to the native parser; their historical expiry does not affect these codec tests.

The sequence is: create; snapshot; edit; second create; second delete; stale edit conflict; exact create replay; tail and historical conflict pages; explicit generic B1 reset; reset tail; acknowledgement. The reset is a protocol fixture, not an enabled production reset endpoint. `reset_tail.json` preserves B1's actual `deleted: true` reset shape.

Regenerate from the repository root with `python -I -B phone/tools/generate_highlight_wire_fixtures.py`. The generator opens only an in-memory database and writes this test-resource directory. Regeneration changes synthetic operation IDs, store lineage, HMAC cursors and timestamps; assertions compare their typed causal relationships rather than those random bytes. Tests consume the committed files and need no Python runtime.
