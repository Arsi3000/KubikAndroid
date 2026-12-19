package com.arsi.kubik.game

/**
 * Хранилище призраков забега — порт `saveGhost` / `loadGhost` из
 * `02-dom-state.js:335-366`. Чистая логика: только `String`, `Int`, `Double`
 * и интерфейс [Storage]. Ни Gdx, ни Android API сюда не входят.
 *
 * Оригинал (02-dom-state.js):
 * ```
 * const raw = localStorage.getItem('gd_ghost_' + levelHash());
 * localStorage.setItem('gd_ghost_' + levelHash(), encoded);
 * if (encoded.length > 200000) return; // >200 КБ — не пишем
 * try { ... } catch(e) {}
 * ```
 * Важно: в ключе участвует именно **хеш уровня** (`levelHash()`), а не `levelId`.
 * `levelId` нужен только вызывающему как удобный идентификатор для [list].
 */
object GhostStore {

    /** Префикс ключа, дословно как в `02-dom-state.js:342,364`. */
    const val KEY_PREFIX: String = "gd_ghost_"

    /**
     * Абстракция над localStorage. На Android реализуется через SharedPreferences
     * (эту реализацию пишет интегратор); в тестах — в памяти.
     */
    interface Storage {
        fun get(key: String): String?
        fun put(key: String, value: String)
        fun remove(key: String)
    }

    /**
     * Ключ вида `gd_ghost_<hash>`.
     *
     * В эталоне `levelHash()` возвращает строку в base36
     * (`(h >>> 0).toString(36)`, см. `Ghost.levelHash(types, beats)`). Здесь
     * принимаем `Int` по контракту задачи и переводим его в беззнаковый base36 —
     * ровно тот же результат, что `Integer.toUnsignedString(h, 36)` в `Ghost`.
     * `levelId` в ключ НЕ входит (как и в оригинале) — он оставлен в сигнатуре
     * для единообразия вызовов.
     */
    fun key(levelId: String, levelHash: Int): String =
        KEY_PREFIX + java.lang.Integer.toUnsignedString(levelHash, 36)

    /**
     * Ключ из уже готовой base36-строки хеша.
     *
     * Нужен интегратору: [Ghost.levelHash] в порте возвращает сразу base36-строку
     * (как `levelHash()` в оригинале), а не Int, и повторно гонять её через
     * [key] значило бы получить ДРУГОЙ ключ — запись не нашлась бы.
     */
    fun keyOf(levelId: String, levelHashBase36: String): String = KEY_PREFIX + levelHashBase36

    /**
     * `saveGhost()` (`02-dom-state.js:349-366`): кодирует [data] через `Ghost.encode`
     * и пишет в хранилище.
     *
     * @return `true`, если запись состоялась; `false`, если данные пустые,
     *         JSON превысил [Ghost.MAX_JSON_CHARS] (200000 символов) или
     *         хранилище бросило исключение (переполнение квоты). Не падает.
     *
     * Ограничение длины проверяется ДО вызова `put`, как в оригинале,
     * поэтому при переполнении квоты старая запись остаётся нетронутой.
     */
    fun save(
        storage: Storage,
        levelId: String,
        levelHash: Int,
        data: Ghost.Data,
    ): Boolean {
        if (data.frames.isEmpty()) return false
        val encoded = Ghost.encode(data)
        if (encoded.length > Ghost.MAX_JSON_CHARS) return false
        return try {
            storage.put(key(levelId, levelHash), encoded)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * `loadGhost()` (`02-dom-state.js:340-347`): читает и разбирает запись.
     * `Ghost.load` уже глотает битый JSON и возвращает `null`; дополнительно
     * ловим ошибки самого хранилища (например, `get` бросил исключение).
     */
    fun load(
        storage: Storage,
        levelId: String,
        levelHash: Int,
    ): Ghost.Data? = try {
        Ghost.load(storage.get(key(levelId, levelHash)))
    } catch (t: Throwable) {
        null
    }

    /**
     * У каких уровней из [levelIds] есть сохранённый призрак.
     *
     * @param hash функция хеша уровня: id → Int. Вызывающий обязан передать
     *   тот же хеш, что использовался при [save] (в эталоне это `levelHash()`).
     * @return список id в порядке поступления, у которых `get` вернул непустую
     *   строку, которую удалось разобрать в корректную запись.
     */
    /**
     * [save] с base36-хешем уровня (см. [keyOf]) — основной путь в игре.
     *
     * Внутри та же проверка длины, что и у Int-варианта: код записи один и тот же,
     * различается только сборка ключа.
     */
    fun save(
        storage: Storage,
        levelId: String,
        levelHashBase36: String,
        data: Ghost.Data,
    ): Boolean {
        if (data.frames.isEmpty()) return false
        val encoded = Ghost.encode(data)
        if (encoded.length > Ghost.MAX_JSON_CHARS) return false
        return try {
            storage.put(keyOf(levelId, levelHashBase36), encoded)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** [load] с base36-хешем уровня (см. [keyOf]). */
    fun load(
        storage: Storage,
        levelId: String,
        levelHashBase36: String,
    ): Ghost.Data? = try {
        Ghost.load(storage.get(keyOf(levelId, levelHashBase36)))
    } catch (t: Throwable) {
        null
    }

    fun list(
        storage: Storage,
        levelIds: List<String>,
        hash: (String) -> Int,
    ): List<String> {
        val out = ArrayList<String>()
        for (id in levelIds) {
            val raw = try {
                storage.get(key(id, hash(id)))
            } catch (t: Throwable) {
                null
            }
            if (Ghost.load(raw) != null) out.add(id)
        }
        return out
    }

    /**
     * Время лучшего забега из записи — последний кадр (`frames.last().beat`).
     *
     * В эталоне запись хранит **биты**, а не секунды (`GHOST_STEP = 0.25` бита,
     * `recordGhost` пишет `music.getBeatFloat()`). Поэтому «время» здесь — это
     * тот же дробный бит, что и в `ghostPoseAt`. Перевод в секунды, если нужен,
     * делается вызывающим через BPM: `beat * 60.0 / bpm`.
     *
     * @return `null`, если записи нет, кадров нет или последний бит нечисловой
     *   (NaN/Infinity).
     */
    fun best(data: Ghost.Data): Double? {
        val frames = data.frames
        if (frames.isEmpty()) return null
        val beat = frames[frames.size - 1].beat
        return if (beat.isNaN() || beat.isInfinite()) null else beat
    }
}
