package ie.stu.arbiter.cli

import ie.stu.arbiter.Arbiter
import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.project.SourceType

/** Placeholder marks left in chapters, for the reminder printed with reports (decision 0851). */
internal object Placeholders {
    /**
     * The placeholder count of each chapter in [chapters], by id. Only Neo chapters have placeholders, so for other
     * sources this is empty. Reading a Neo chapter again is cheap; a chapter that cannot be read is left out.
     */
    suspend fun count(arbiter: Arbiter, chapters: List<ChapterRef>): Map<String, Int> {
        if (arbiter.project?.config?.source?.type != SourceType.NEO) return emptyMap()
        return chapters.mapNotNull { ref ->
            try {
                ref.id to arbiter.load(ref.id).placeholderCount
            } catch (e: ArbiterException) {
                null
            }
        }.toMap()
    }
}
