# 0006. Neo integration is read-only, strips ghost text, uses outline cards

- Status: Proposed
- Date: 2026-12-01
- Workstream: ORC

## Context
Neo has no plugin API. It stores one folder per book (`book.json`, `chapters/<id>.html`). Outline-card notes are copied into chapter HTML as `<p class="ghost">` paragraphs, and placeholders appear as `ph-mark` spans. Neo autosaves, snapshots and zips backups of its library.

## Decision
- Arbiter only ever reads a Neo library.
- A built-in `neo` ingest preset removes ghost paragraphs and placeholder marks, and keeps scene breaks.
- Outline-card notes (`chapterNotes`, `sectionNotes`) become OUTLINE contracts by default. `contracts.outline_cards: false` turns this off.
- Contracts, cache and config live in the Arbiter project folder and refer to chapters by Neo's stable chapter IDs.

## Alternatives considered
- Writing sidecar files into the library: risks interfering with Neo's saving, snapshots and backups.
- Ignoring outline cards: throws away contracts the writer has already written.

## Consequences
Works with any Neo version that keeps this file layout. If Neo changes its markup, only the `neo` preset needs updating.
