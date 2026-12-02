package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory

/**
 * Phase 1 stand-in: the v1 single-contract prompt (replaced by VER's prompt v2).
 */
object PromptBuilder {

    /**
     * Build a verification prompt for a single contract.
     *
     * @param prose The chapter prose to analyze
     * @param contract The contract to verify
     * @return A structured prompt requesting JSON-formatted verification results
     */
    fun buildVerificationPrompt(prose: String, contract: Contract): String {
        val categoryInstruction = getCategoryInstruction(contract.category)

        return """
You are a literary analyst verifying whether prose fulfills specific narrative contracts.

## PROSE TO ANALYZE:
```
$prose
```

## CONTRACT TO VERIFY:
- Path: ${contract.path}
- Requirement: "${contract.description}"
- Category: ${contract.category.name}

## CATEGORY INSTRUCTION:
$categoryInstruction

## YOUR TASK:
Analyze the prose and determine if it fulfills the contract requirement.

Respond with EXACTLY this JSON format (no markdown, no explanation outside the JSON):
{
  "status": "satisfied|partial|not_found|violated",
  "confidence": "high|medium|low",
  "evidence": "Quote the relevant passage verbatim (or null if not found)",
  "note": "Brief clarification if needed (or null)"
}

## STATUS DEFINITIONS:
- "satisfied": The requirement is clearly and fully met
- "partial": The requirement is implied or partially met
- "not_found": No evidence for or against the requirement
- "violated": The prose contradicts the requirement

## CONFIDENCE DEFINITIONS:
- "high": Clear, unambiguous evidence
- "medium": Reasonable interpretation but some ambiguity
- "low": Uncertain or requires significant inference

Respond ONLY with the JSON object:
""".trimIndent()
    }

    private fun getCategoryInstruction(category: ContractCategory): String = when (category) {
        ContractCategory.MUST_ESTABLISH ->
            "This is a MUST_ESTABLISH contract. The prose should introduce or make clear this element to the reader."

        ContractCategory.MUST_OCCUR ->
            "This is a MUST_OCCUR contract. The prose should contain this event or beat happening."

        ContractCategory.MUST_ACHIEVE ->
            "This is a MUST_ACHIEVE contract. The prose should demonstrate this craft-level goal."

        ContractCategory.MUST_NOT ->
            "This is a MUST_NOT contract. The prose should AVOID this anti-pattern. Status 'satisfied' means the anti-pattern is NOT present. Status 'violated' means the anti-pattern IS present."

        ContractCategory.STATE_AFTER ->
            "This is a STATE_AFTER contract. By the end of the prose, this state should be established."

        ContractCategory.OUTLINE ->
            "This is an OUTLINE contract: a terse note from the author's outline. Judge whether the prose accomplishes what the note intends."
    }
}
