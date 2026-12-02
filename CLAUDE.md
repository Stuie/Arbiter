# Arbiter

A command-line tool for verifying that prose chapters fulfill their narrative contracts.

## Purpose

Arbiter reads a chapter draft (markdown) and a contracts file (YAML), then uses a local LLM to verify whether the prose satisfies the stated requirements. It is designed for authors who want structured, verifiable goals for each chapter of a larger work.

Arbiter is not authoritative—it flags confidence levels and provides evidence for its assessments. The author makes final decisions.

## Technical Stack

- **Language**: Kotlin (JVM)
- **Build**: Gradle with Kotlin DSL
- **LLM Backend**: Ollama (local), specifically GPT OSS 20B
- **Dependencies**:
    - `kaml` or `kotlinx-serialization` for YAML parsing
    - `ktor-client` or `java.net.http` for HTTP calls to Ollama

## Directory Structure (for a novel project using Arbiter)
```
my-novel/
├── chapters/
│   ├── 01/
│   │   ├── draft.md          # The prose
│   │   ├── contracts.yaml    # Requirements for this chapter
│   │   └── resources/        # Optional: images, reference material
│   ├── 02/
│   │   ├── draft.md
│   │   └── contracts.yaml
│   └── ...
└── notes/
    └── ...
```

## File Formats

### draft.md

Plain markdown prose. No special annotations required (annotations may be supported later for explicit contract fulfillment markers).

### contracts.yaml

Structured requirements the chapter must fulfill. Top-level keys:
```yaml
must_establish:
  # Things that must be introduced or made clear to the reader
  protagonist:
    - name: "Character's name introduced"
    - trait: "Description of trait to establish"
  world:
    - detail: "Specific worldbuilding element"

must_occur:
  # Events or beats that must happen in the chapter
  - "Description of event or plot beat"
  - "Another required occurrence"

must_achieve:
  # Craft-level goals
  - hook: "First line earns the second"
  - pov_grounding: "World filtered through character perspective"

must_not:
  # Constraints and anti-patterns to avoid
  - exposition_dump: "No unfiltered blocks of world history"
  - "Other constraint description"

state_after:
  # Expected state at chapter end (for continuity tracking)
  character_name:
    location: "Where they are"
    knowledge:
      - "What they know"
    emotional_state: "How they feel"
```

The schema is flexible. Arbiter will parse all keys and treat leaf strings as individual contracts to verify.

## Ollama API

Ollama runs locally on `http://localhost:11434`.

**Generate endpoint**:
```
POST http://localhost:11434/api/generate
Content-Type: application/json

{
  "model": "gpt-oss-20b",
  "prompt": "...",
  "stream": false
}
```

Response includes `response` field with generated text.

Verify Ollama is running: `curl http://localhost:11434/api/tags`

## Usage (Target CLI)
```bash
# From within a chapter directory
arbiter verify

# Or specify paths explicitly
arbiter verify --draft ./draft.md --contracts ./contracts.yaml

# Output options
arbiter verify --format json
arbiter verify --format text
```

## Output Format

For each contract, Arbiter reports:

- **status**: `satisfied` | `partial` | `not_found` | `violated`
- **confidence**: `high` | `medium` | `low`
- **evidence**: Quote or description of relevant passage (if found)
- **note**: Optional clarification from the LLM

Example text output:
```
Chapter: 01/draft.md
Contracts: 01/contracts.yaml

✓ protagonist.name [high]
  Evidence: "Renick Val wiped the sweat from his forehead"

? must_occur.status_quo [medium]
  Evidence: "He was only a couple more days from securing his own"
  Note: Implied but not explicitly stated

✗ must_achieve.one_vivid_detail [low]
  No specific memorable detail about Orbis found
  
Summary: 12/15 satisfied, 2 partial, 1 not found
```

## Development Guidelines

- Keep the core verification logic separate from I/O (parsing, API calls, output formatting)
- Use data classes for contracts and verification results
- Prompt engineering is critical—the prompt sent to Ollama should be clear, structured, and ask for evidence
- Handle Ollama connection failures gracefully
- Aim for a single fat JAR as build output (`./gradlew shadowJar` or similar)

## Future Considerations (not in scope now)

- Inline annotations in markdown to explicitly mark contract fulfillment
- Multiple draft versions per chapter
- State tracking across chapters for continuity verification
- Alternative LLM backends (Claude API, OpenAI, etc.)
- Manifest-based chapter ordering and versioning

## Running Locally

1. Ensure Ollama is running with the model loaded:
```bash
   ollama run gpt-oss-20b
```

2. Build the project:
```bash
   ./gradlew build
```

3. Run verification:
```bash
   java -jar build/libs/arbiter.jar verify
```
