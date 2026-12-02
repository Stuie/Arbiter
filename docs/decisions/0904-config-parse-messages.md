# 0904. Unknown keys inside a section, and a byte-order mark

- Status: Proposed
- Date: 2026-12-01
- Workstream: FIX

## Context
Decision 0105 promised that an unknown key names the key, its section and the valid keys, and that `api_key` gets a hint to use an environment variable. kaml reports an unknown key inside a section wrapped in `InvalidPropertyValueException`, so the message for `llm: {temprature: 0.5}` was kaml's generic text, and the api-key hint fired only at the top level (finding S-DEC-0105-APIKEY). Separately, a file saved by Notepad with a byte-order mark failed to parse (C1-04).

## Decision
- The parser walks the exception's cause chain (at most 16 levels) to find the unknown-key error. The section is taken from the wrapping exceptions' property names. The message is "unknown key 'x' in 'llm'. Valid keys here: ...", with the line of the unknown key.
- The api-key hint applies to `api_key` at any depth.
- A leading U+FEFF is removed before parsing.

## Alternatives considered
- Pre-validating the YAML tree against a hand-written key list: a second copy of the schema to keep in step with the data classes.

## Consequences
The message depends on kaml's exception structure; a kaml upgrade that changes it falls back to the generic message, which the tests would catch.
