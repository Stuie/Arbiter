package ie.stu.arbiter.contracts

import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractFormat
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.ContractPath

/**
 * Keeps contract paths unique (decision 0300). Wherever contracts from several places come together (one file,
 * several files for one chapter, several sources), the first contract with a path wins and every later one with
 * the same path is dropped with a [Severity.ERROR] warning that names both locations.
 *
 * The one intended overlap is a contract file that uses an outline card's path (`outline.chapter`,
 * `outline.<section id>`): the file's contract overrides the card, and the dropped card gets only an
 * [Severity.INFO] note (decisions 0305, 0905).
 */
internal object ContractMerger {

    /** [contracts] without later duplicates of a path, plus one ERROR per dropped contract. */
    fun dedupe(contracts: List<Contract>): Pair<List<Contract>, List<ContractWarning>> {
        val seen = HashMap<ContractPath, Contract>()
        val kept = ArrayList<Contract>(contracts.size)
        val errors = ArrayList<ContractWarning>()
        for (contract in contracts) {
            val first = seen.putIfAbsent(contract.path, contract)
            if (first == null) kept += contract else errors += duplicate(contract, first)
        }
        return kept to errors
    }

    /**
     * Concatenates [parts] in order (contracts, warnings, distinct sources), dropping contracts whose path an
     * earlier part (or an earlier contract of the same part) already used.
     */
    fun merge(parts: List<ContractSet>): ContractSet {
        if (parts.isEmpty()) return ContractSet.EMPTY
        if (parts.size == 1) {
            val (kept, errors) = dedupe(parts[0].contracts)
            return ContractSet(kept, parts[0].warnings + errors, parts[0].sources.distinct())
        }
        val seen = HashMap<ContractPath, Contract>()
        val contracts = ArrayList<Contract>()
        val warnings = ArrayList<ContractWarning>()
        val sources = LinkedHashSet<String>()
        for (part in parts) {
            warnings += part.warnings
            sources += part.sources
            for (contract in part.contracts) {
                val first = seen.putIfAbsent(contract.path, contract)
                if (first == null) contracts += contract else warnings += duplicate(contract, first)
            }
        }
        return ContractSet(contracts, warnings, sources.toList())
    }

    /**
     * The warning for [dropped], whose path [kept] already uses: an ERROR, or an INFO when a contract file
     * overrides an outline card.
     */
    fun duplicate(dropped: Contract, kept: Contract): ContractWarning =
        if (dropped.origin?.format == ContractFormat.OUTLINE_CARD && kept.origin?.format != ContractFormat.OUTLINE_CARD) {
            ContractWarning(
                "Outline card '${dropped.path}' is overridden by the contract at ${where(kept.origin)}",
                Severity.INFO,
                dropped.origin.file,
                dropped.origin.line,
            )
        } else {
            ContractWarning(
                "Duplicate contract path '${dropped.path}' (already used at ${where(kept.origin)}); this contract is ignored",
                Severity.ERROR,
                dropped.origin?.file,
                dropped.origin?.line,
            )
        }

    /** `file:line`, `file`, or the format name when the contract did not come from a file. */
    fun where(origin: ContractOrigin?): String = when {
        origin == null -> "an unknown location"
        origin.file != null && origin.line != null -> "${origin.file}:${origin.line}"
        origin.file != null -> origin.file
        else -> origin.format.name.lowercase().replace('_', ' ')
    }
}
