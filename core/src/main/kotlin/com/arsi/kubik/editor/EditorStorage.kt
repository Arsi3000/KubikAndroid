package com.arsi.kubik.editor

import com.arsi.kubik.editor.EditorModel.decodeLevel
import com.arsi.kubik.editor.EditorModel.encodeLevel
import com.arsi.kubik.editor.EditorModel.json
import com.arsi.kubik.editor.EditorModel.parseJson

/**
 * Хранение пользовательских уровней — порт `saveLevel` / `loadLevel` /
 * `exportLevel` / `importLevel` из `09-api.js` (и ключей из `08-editor.js`).
 *
 * Чистая логика: только `String`, `Int`, `Double`, `Boolean`, `Map`, `List`
 * и интерфейс [Store]. Ни Gdx, ни Android API, ни DOM сюда не входят.
 *
 * Оригинал (`09-api.js:18-44`):
 * ```
 * saveLevel(data) { localStorage.setItem('gd_level', JSON.stringify(data)); ... }
 * loadLevel(data) { if (data && Array.isArray(data.objects)) ...;
 *                   const raw = localStorage.getItem('gd_level');
 *                   if (!raw) return null;
 *                   try { const d = JSON.parse(raw); ...; return d; } catch(e) { return null; } }
 * exportLevel()   { return btoa(unescape(encodeURIComponent(JSON.stringify(currentLevelData)))); }
 * importLevel(s)  { const data = JSON.parse(decodeURIComponent(escape(atob(s)))); ...; return data; }
 * ```
 *
 * Важно: в эталоне `gd_level` — одна «текущая» ячейка (автосохранение), а не
 * каталог именованных уровней. Имя уровня в неё НЕ пишется. Здесь поверх этого
 * механизма добавлен каталог: `gd_custom_levels` — JSON-массив имён в порядке
 * добавления, а сам уровень лежит под ключом `gd_level_<name>`. Так что
 * `gd_level` остаётся совместимым «текущим слотом», а именованные слоты — новые.
 * Ключ `gd_custom_levels` в исходниках GD не встречается; имя взято из ТЗ.
 *
 * JSON-парсер/сериализатор НЕ дублируется: используются [json] / [parseJson]
 * и [encodeLevel] / [decodeLevel] из готового порта `EditorModel`.
 */
object EditorStorage {

    /**
     * Абстракция над localStorage. На Android реализуется через SharedPreferences
     * (эту реализацию пишет интегратор); в тестах — в памяти.
     *
     * Отдельный интерфейс, а не `Skins.Store` (там только get/put) и не
     * `GhostStore.Storage` (другой пакет, тоже без remove/keys): здесь нужны
     * [remove] и [keys] для каталога и удаления.
     */
    interface Store {
        fun get(key: String): String?
        fun put(key: String, value: String)
        fun remove(key: String)
        fun keys(prefix: String): List<String>
    }

    /** Ключ «текущего» уровня, дословно как в `09-api.js:20,30`. */
    const val KEY_CURRENT: String = "gd_level"

    /** Ключ каталога имён пользовательских уровней (из ТЗ). */
    const val KEY_INDEX: String = "gd_custom_levels"

    /** Префикс именованного слота: `gd_level_<name>`. */
    const val KEY_PREFIX: String = "gd_level_"

    /** Ключ именованного уровня. */
    fun key(name: String): String = KEY_PREFIX + name

    // ---- Внутренние помощники ----

    /** Читает каталог имён; битый/чужой JSON и ошибки хранилища → пустой список. */
    private fun readIndex(store: Store): MutableList<String> {
        val raw = try { store.get(KEY_INDEX) } catch (t: Throwable) { return mutableListOf() }
            ?: return mutableListOf()
        val parsed = try { parseJson(raw) } catch (t: Throwable) { return mutableListOf() }
        if (parsed !is List<*>) return mutableListOf()
        val out = LinkedHashSet<String>()
        for (item in parsed) if (item is String && item.isNotEmpty()) out.add(item)
        return out.toMutableList()
    }

    /** Пишет каталог имён. Возвращает false, если хранилище бросило. */
    private fun writeIndex(store: Store, names: List<String>): Boolean = try {
        store.put(KEY_INDEX, json(names))
        true
    } catch (t: Throwable) {
        false
    }

    /** Приводит разобранный JSON уровня к `Map<String, Any?>`. */
    @Suppress("UNCHECKED_CAST")
    private fun asLevelMap(v: Any?): Map<String, Any?>? =
        (v as? Map<String, Any?>)?.let { LinkedHashMap(it) }

    // ---- Публичный API ----

    /**
     * `saveLevel()` (`09-api.js:18-23`): сериализует [data] через `JSON.stringify`
     * и пишет в текущий слот. Дополнительно (каталог) создаёт/обновляет именованный
     * слот `gd_level_<name>` и добавляет имя в `gd_custom_levels` в порядке
     * добавления (повторное сохранение того же имени не дублирует запись).
     *
     * Все операции с хранилищем изолированы: при любой ошибке возвращается
     * `false`, исключение наружу не уходит. Частичная запись возможна — как и
     * в оригинале, где `put` последний и ошибка ловится без отката.
     *
     * @return `true`, если запись (в том числе каталога) состоялась.
     */
    fun save(store: Store, name: String, data: Map<String, Any?>): Boolean {
        if (name.isEmpty()) return false
        val encoded = try { json(data) } catch (t: Throwable) { return false }
        return try {
            store.put(KEY_CURRENT, encoded)
            store.put(key(name), encoded)
            val names = readIndex(store)
            if (name !in names) names.add(name)
            writeIndex(store, names)
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * `loadLevel()` (`09-api.js:25-34`): читает именованный слот. Если его нет,
     * fallback на текущий слот `gd_level`. Битый JSON, не-объект и ошибки
     * хранилища дают `null` — ровно как `catch(e){ return null }` в оригинале.
     */
    fun load(store: Store, name: String): Map<String, Any?>? {
        val raw = try {
            store.get(key(name)) ?: store.get(KEY_CURRENT)
        } catch (t: Throwable) {
            return null
        } ?: return null
        return try {
            asLevelMap(parseJson(raw))
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Имена сохранённых пользовательских уровней в порядке добавления
     * (содержимое `gd_custom_levels`). Ошибки/битый каталог → пустой список.
     */
    fun list(store: Store): List<String> = readIndex(store).toList()

    /**
     * Удаляет именованный слот и убирает имя из каталога.
     *
     * @return `true`, если удалось удалить слот; `false`, если хранилище бросило.
     * current-слот `gd_level` не трогается (в оригинале отдельного `deleteLevel` нет).
     */
    fun delete(store: Store, name: String): Boolean {
        if (name.isEmpty()) return false
        return try {
            store.remove(key(name))
            val names = readIndex(store)
            if (names.remove(name)) writeIndex(store, names) else true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * `exportLevel()` (`09-api.js:35-37`): `btoa(unescape(encodeURIComponent(JSON.stringify(data))))`.
     * [encodeLevel] из `EditorModel` — точный порт этой цепочки (UTF-8 → base64
     * через `jsBtoa` над `json(data)`). Возвращает base64-строку.
     */
    fun exportJson(data: Map<String, Any?>): String = encodeLevel(data)

    /**
     * `importLevel()` (`09-api.js:38-44`): `JSON.parse(decodeURIComponent(escape(atob(str))))`.
     * [decodeLevel] из `EditorModel` — точный порт (base64 → UTF-8 → `parseJson`).
     * Битый base64/JSON, не-объект и пустота → `null`.
     */
    fun importJson(text: String): Map<String, Any?>? = try {
        decodeLevel(text)
    } catch (t: Throwable) {
        null
    }
}
