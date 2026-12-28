package com.refinvest.core.tradingreview.adapter.reviewapi

import java.nio.ByteBuffer
import java.time.OffsetDateTime
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory

/**
 * Checks one JSON value while it is read, without building a tree of the response. [read] starts at the first
 * token of the value and ends at its last one. It returns a scalar as it is, an array as its size and an object as what its
 * check returns, unless a shape says otherwise.
 */
internal fun interface JsonShape {
    fun read(parser: JsonParser): Any?
}

private val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
    .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(16).maxNameLength(256)
        .maxStringLength(64 * 1024).maxNumberLength(20).maxTokenCount(2L shl 20).build()).build()

/** Returns what [JsonShape.read] returned, or throws unless [body] is exactly one value of this shape. */
internal fun JsonShape.check(body: ByteArray): Any? {
    val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
    return json.createParser(text).use(::readOnly)
}

/** Reads the one value [parser] is at the start of, and nothing after it. */
internal fun JsonShape.readOnly(parser: JsonParser): Any? {
    parser.nextToken()
    val value = read(parser)
    require(parser.nextToken() == null)
    return value
}

/** An object with every required field and no unknown one. [check] sees the values [JsonShape.read] returned. */
internal fun objectOf(
    required: Map<String, JsonShape>, optional: Map<String, JsonShape> = emptyMap(), check: (Map<String, Any?>) -> Any? = {},
): JsonShape {
    val fields = required + optional
    return JsonShape { parser ->
        require(parser.currentToken() == JsonToken.START_OBJECT)
        val values = HashMap<String, Any?>()
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            val name = parser.currentName()
            val shape = requireNotNull(fields[name])
            parser.nextToken()
            values[name] = shape.read(parser)
        }
        require(values.keys.containsAll(required.keys))
        check(values)
    }
}

/** An object whose names are data, such as counts by reason. */
internal fun entriesOf(value: JsonShape) = JsonShape { parser ->
    require(parser.currentToken() == JsonToken.START_OBJECT)
    while (parser.nextToken() != JsonToken.END_OBJECT) {
        require(parser.currentName().isNotEmpty())
        parser.nextToken()
        value.read(parser)
    }
}

internal fun listOfShape(item: JsonShape, size: IntRange = 0..Int.MAX_VALUE, unique: Boolean = false) = JsonShape { parser ->
    require(parser.currentToken() == JsonToken.START_ARRAY)
    val seen = HashSet<Any?>()
    var count = 0
    while (parser.nextToken() != JsonToken.END_ARRAY) {
        val value = item.read(parser)
        count++
        require(!unique || seen.add(value))
    }
    require(count in size)
    count
}

/** An array that returns what its items returned, for a check between them. Only for arrays with a small upper [size]. */
internal fun valuesOf(item: JsonShape, size: IntRange) = JsonShape { parser ->
    val values = mutableListOf<Any?>()
    listOfShape({ item.read(it).also(values::add) }, size).read(parser)
    values
}

/** An array of exactly these items in this order. It returns what they returned. */
internal fun tupleOf(items: List<JsonShape>) = JsonShape { parser ->
    require(parser.currentToken() == JsonToken.START_ARRAY)
    val values = items.map { item ->
        parser.nextToken()
        item.read(parser)
    }
    require(parser.nextToken() == JsonToken.END_ARRAY)
    values
}

internal fun nullable(shape: JsonShape) = JsonShape { parser ->
    if (parser.currentToken() == JsonToken.VALUE_NULL) null else shape.read(parser)
}

internal val alwaysNull = JsonShape { parser -> require(parser.currentToken() == JsonToken.VALUE_NULL).let { null } }

internal val boolean = JsonShape { parser ->
    require(parser.currentToken() == JsonToken.VALUE_TRUE || parser.currentToken() == JsonToken.VALUE_FALSE)
    parser.currentToken() == JsonToken.VALUE_TRUE
}

internal fun integer(range: LongRange) = JsonShape { parser ->
    require(parser.currentToken() == JsonToken.VALUE_NUMBER_INT)
    parser.longValue.also { require(it in range) }
}

internal fun text(accepts: (String) -> Boolean) = JsonShape { parser ->
    require(parser.currentToken() == JsonToken.VALUE_STRING)
    // A lone surrogate or NUL is not text this service can hand on.
    parser.string.also { require('\u0000' !in it && Charsets.UTF_8.newEncoder().canEncode(it) && accepts(it)) }
}

internal val text = text { it.isNotEmpty() }
internal fun text(pattern: Regex) = text(pattern::matches)
internal fun oneOf(vararg values: String) = values.toSet().let { allowed -> text(allowed::contains) }
internal val dateTime = text { runCatching { OffsetDateTime.parse(it) }.isSuccess }
