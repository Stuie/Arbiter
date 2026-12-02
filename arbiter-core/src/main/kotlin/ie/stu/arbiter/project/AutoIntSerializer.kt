package ie.stu.arbiter.project

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Serializes an optional positive whole number written either as an integer or as the word `auto`
 * (meaning null). Used for `llm.context_tokens`.
 */
@OptIn(ExperimentalSerializationApi::class)
internal object AutoIntSerializer : KSerializer<Int?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ie.stu.arbiter.project.AutoInt", PrimitiveKind.STRING).nullable

    override fun deserialize(decoder: Decoder): Int? {
        if (!decoder.decodeNotNullMark()) return decoder.decodeNull()
        val raw = decoder.decodeString().trim()
        if (raw.equals("auto", ignoreCase = true)) return null
        return raw.toIntOrNull() ?: throw SerializationException("expected 'auto' or a whole number but got '$raw'")
    }

    override fun serialize(encoder: Encoder, value: Int?) {
        encoder.encodeString(value?.toString() ?: "auto")
    }
}
