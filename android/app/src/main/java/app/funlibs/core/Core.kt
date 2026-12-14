package app.funlibs.core

import android.content.Context
import android.os.Looper
import android.util.Log
import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSFunction
import com.whl.quickjs.wrapper.QuickJSContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Runs `FunLibsCore.js`: the shared game rules (`core/src/game`) and UI strings (`core/src/i18n`), bundled by
 * `core/build.mjs`. The iOS app runs the same bundle in JavaScriptCore (`ios/FunLibs/Core/Core.swift`).
 * One source of truth for the word rules and translations of all 24 languages.
 *
 * A QuickJS context belongs to the thread that made it, so every call runs on the main thread, like the
 * Swift `Core`, which is on the main actor. A call from another thread waits for the main thread.
 */
object Core {
    private lateinit var appContext: Context
    private var context: QuickJSContext? = null
    private var bridge: JSFunction? = null

    /** Strings without arguments never change, so each is looked up once per language. */
    private val stringCache = HashMap<String, String>()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun bridge(): JSFunction {
        bridge?.let { return it }
        QuickJSLoader.init()
        val ctx = QuickJSContext.create()
        // QuickJS measures its stack from where the context was made, and its default limit is small. A string
        // looked up deep inside a Compose layout or draw pass then failed with "stack overflow". The main thread
        // has 8 MB; allow half of it.
        ctx.setMaxStackSize(4 * 1024 * 1024)
        val script = appContext.assets.open("FunLibsCore.js").bufferedReader().use { it.readText() }
        ctx.evaluate(script, "FunLibsCore.js")
        val fn = ctx.globalObject.getJSObject("FunLibsCore").getJSFunction("json")
        context = ctx
        bridge = fn
        return fn
    }

    /** Calls `FunLibsCore.<name>(…)`, or `FunLibsCore.game.<name>(…)` for a path like "game.storySegments". */
    fun call(path: String, args: List<Any?> = emptyList()): JsonElement {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            return runBlocking(Dispatchers.Main) { call(path, args) }
        }
        return try {
            val out = bridge().call(path, toJson(args).toString()) as? String ?: return JsonNull
            Json.parseToJsonElement(out)
        } catch (e: Exception) {
            Log.e("FunLibsCore", "$path failed", e)
            JsonNull
        }
    }

    fun string(language: String, path: String, args: List<Any?>): String {
        val key = "$language|$path"
        if (args.isEmpty()) stringCache[key]?.let { return it }
        val found = (call("t", listOf(language, path, args)) as? JsonPrimitive)?.contentOrNull
        // A failed call shows the key, but isn't cached: the next lookup tries again.
        if (found != null && args.isEmpty()) stringCache[key] = found
        return found ?: path
    }

    fun value(language: String, path: String): JsonElement = call("value", listOf(language, path))

    fun keys(language: String, path: String): List<String> =
        (call("keys", listOf(language, path)) as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()

    /** Loads the script ahead of the first screen that needs it. */
    fun warmUp() {
        string("en", "common.back", emptyList())
    }

    /** Kotlin values → JSON for the bridge. */
    fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Enum<*> -> JsonPrimitive(value.name)
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to toJson(v) })
        is Iterable<*> -> JsonArray(value.map { toJson(it) })
        is Array<*> -> JsonArray(value.map { toJson(it) })
        else -> JsonPrimitive(value.toString())
    }
}

/**
 * The UI strings in one language. The typed accessors (`str.common.back`, `str.game.wordOf(1, 5)`) are
 * generated into `StringsGenerated.kt`, the same paths as the Swift `str`.
 */
data class Strings(val language: String) {
    fun t(path: String, args: List<Any?> = emptyList()): String = Core.string(language, path, args)

    /** A list returned by a string function, like `plus.cardBullets(limit)`. */
    fun tlist(path: String, args: List<Any?> = emptyList()): List<String> =
        (Core.call("tl", listOf(language, path, args)) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

    /** A list of objects returned by a string function, like `plus.benefits(limit, free)`. */
    fun tdicts(path: String, args: List<Any?> = emptyList()): List<Map<String, String>> =
        (Core.call("td", listOf(language, path, args)) as? JsonArray)?.mapNotNull { item ->
            (item as? JsonObject)?.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull ?: "" }
        } ?: emptyList()

    fun list(path: String): List<String> =
        (Core.value(language, path) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

    /** A string found by a path built at run time, like "packs.list.christmas.title" or "tags.Funny". */
    fun dynamic(path: String, args: List<Any?> = emptyList()): String = t(path, args)

    fun keys(path: String): List<String> = Core.keys(language, path)
}

internal fun JsonElement.stringList(): List<String> =
    (this as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

internal fun JsonElement.arrayOrEmpty(): List<JsonElement> = (this as? JsonArray)?.jsonArray ?: emptyList()
