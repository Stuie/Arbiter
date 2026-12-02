# 0901. Watch routing compares against what it last routed, not the last scan

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
`ContractDirectorySource.affectedChapters` decides which chapters a changed contract file touches by comparing the file's chapter attribution before and after the change. "Before" came from a map that every `contractsFor` scan overwrote. A scan that ran between the edit and its routing (for example a re-verify triggered by another change) recorded the new attribution, so moving a file from chapter 2 to chapter 3 re-verified only chapter 3 and left chapter 2 with stale contracts (findings C1-06, C2-01).

## Decision
- Scans only seed the map (`putIfAbsent`) for files the router has not seen.
- `affectedChapters` is the only place that replaces an entry: it reads the file's current attribution, routes to both the old and the new chapters, then stores the new one.

## Alternatives considered
- Snapshotting attributions at each watch event: needs the facade to know about contract-source internals.
- Re-verifying every chapter when any contract file changes: correct but slow for a long novel.

## Consequences
The map is now the router's memory. A file first seen during a scan is routed correctly on its first edit because the scan seeded its original attribution.
